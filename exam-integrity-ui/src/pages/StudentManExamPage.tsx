/** FE-14: Student exam-taking page */
import React, { useState, useCallback, useEffect, useRef } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useNavigate, useParams } from 'react-router-dom';
import { Alert } from '@mui/material';
import { toast } from 'react-toastify';
import {
  Card,
  Divider,
  cn,
  ExamIntegrityStudentExamTemplate as StudentManExamLayout,
  ExamIntegrityStudentExamHeader as StudentManExamHeader,
  ExamIntegrityStudentExamNavigationBar as StudentManExamNavigationBar,
  ExamIntegrityStudentSubmitModal as StudentManSubmitModal,
  ExamIntegrityStudentFlaggedSidebar as StudentManFlaggedSidebar,
  ExamIntegrityQuestionPanel as StudentManQuestionPanel,
  ExamIntegrityStudentQuestTrail,
  type QuestionOption,
  Skeleton,
} from '@hvantran/ui-component-library';
import { useSession, useQuestion, useSaveAnswer, useSubmitExam } from '../hooks/useSession';
import { useExam } from '../hooks/useExams';
import { useWebSocketTimer } from '../hooks/useWebSocketTimer';
import { useProctor } from '../hooks/useProctor';
import { useExamLayoutTheme } from '../hooks/useGradeTheme';
import { sessionService } from '../services/sessionService';
import type { AnswerPart, AnswerPayload } from '../types/exam.types';

type AnswerDraft = { questionId: string; payload: AnswerPayload };

const extractFinalComplexResult = (raw: string): string => {
  const equalsLines = raw
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => line.startsWith('='));

  const lastEqualsLine = equalsLines[equalsLines.length - 1];
  if (!lastEqualsLine) {
    return '';
  }

  const content = lastEqualsLine.slice(1).trim();
  if (!content) {
    return '';
  }

  const segments = content
    .split('=')
    .map((segment) => segment.trim())
    .filter(Boolean);
  return segments[segments.length - 1] ?? '';
};

const toPersistedPartAnswer = (answer: string, _prompt: string): string => {
  // Always store the full answer / work text. For complex formulas this preserves
  // the student's working steps so the teacher can review them during scoring.
  return answer.trim();
};

const serializeAnswerParts = (parts: AnswerPart[], promptsByKey: Record<string, string>): string =>
  parts
    .map((part) => ({
      key: part.key,
      answer: toPersistedPartAnswer(part.answer, promptsByKey[part.key] ?? ''),
    }))
    .filter((part) => part.answer.length > 0)
    .map((part) => `${part.key}) ${part.answer}`)
    .join('\n\n');

const ExamPage: React.FC = () => {
  const { sessionId = '' } = useParams<{ sessionId: string }>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [currentQuestion, setCurrentQuestion] = useState(1);
  const [showSubmitModal, setShowSubmitModal] = useState(false);
  const [reviewFlaggedMode, setReviewFlaggedMode] = useState(false);
  const [flaggedReviewIndex, setFlaggedReviewIndex] = useState(0);
  const [drafts, setDrafts] = useState<Record<number, AnswerDraft>>({});
  const draftsRef = useRef<Record<number, AnswerDraft>>({});
  const pendingSaves = useRef(Promise.resolve());
  const dirtyDrafts = useRef(new Map<number, AnswerDraft>());
  const failedDrafts = useRef(new Set<number>());
  const forceSubmitted = useRef(false);
  const submitting = useRef(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [questionNavigationPending, setQuestionNavigationPending] = useState(false);
  const questionNavigationInProgress = useRef(false);

  const flaggedMap: Record<number, boolean> = {};
  const answeredMap: Record<number, boolean> = {};
  Object.entries(drafts).forEach(([number, { payload }]) => {
    flaggedMap[Number(number)] = payload.flaggedForReview;
    answeredMap[Number(number)] = Boolean(
      payload.answer.trim() ||
      payload.answerParts?.some((part) => part.answer.trim()) ||
      payload.pictureDrawing?.strokes.length,
    );
  });
  const flaggedNumbers = Object.entries(flaggedMap)
    .filter(([_, flagged]) => flagged)
    .map(([num]) => Number(num))
    .sort((a, b) => a - b);
  const inReviewFlagged = reviewFlaggedMode && flaggedNumbers.length > 0;
  const activeFlaggedIndex = Math.min(flaggedReviewIndex, Math.max(0, flaggedNumbers.length - 1));
  const flaggedQuestionNumber = inReviewFlagged
    ? flaggedNumbers[activeFlaggedIndex]
    : currentQuestion;

  const { data: session, isLoading: sessionLoading } = useSession(sessionId);
  const { data: question, isLoading: questionLoading } = useQuestion(
    sessionId,
    flaggedQuestionNumber,
  );
  const { data: exam } = useExam(session?.examId ?? '');
  const saveAnswer = useSaveAnswer(sessionId);
  const submitExam = useSubmitExam(sessionId);

  const handleForceSubmit = useCallback(() => {
    forceSubmitted.current = true;
    queryClient.invalidateQueries({ queryKey: ['student-results'] });
    queryClient.invalidateQueries({ queryKey: ['session', sessionId] });
    navigate('/my-exams', { replace: true });
  }, [navigate, queryClient, sessionId]);

  const { remaining } = useWebSocketTimer(sessionId, handleForceSubmit);
  useProctor(sessionId, session?.studentId ?? '');

  const displayRemaining = remaining ?? session?.remainingSeconds ?? null;
  const totalQuestions = exam?.questionCount ?? 0;
  const answeredCount = Object.values(answeredMap).filter(Boolean).length;
  const gradeLevelTag = exam?.tags?.find((tag) => /(?:grade|lop|lớp)\s*\d+/iu.test(tag));
  const examLayoutTheme = useExamLayoutTheme(exam?.tags);

  useEffect(() => {
    if (session?.status === 'FORCE_SUBMITTED') {
      forceSubmitted.current = true;
      queryClient.invalidateQueries({ queryKey: ['student-results'] });
      navigate('/my-exams', { replace: true });
    }
  }, [navigate, queryClient, session?.status]);

  useEffect(() => {
    if (!question || draftsRef.current[flaggedQuestionNumber]) return;
    const saved = question.savedAnswer;
    const draft: AnswerDraft = {
      questionId: question.id,
      payload: {
        answer: saved?.answer ?? '',
        answerParts: saved?.answerParts ?? [],
        flaggedForReview: saved?.flaggedForReview ?? false,
        pictureDrawing: saved?.pictureDrawing ?? undefined,
      },
    };
    draftsRef.current = { ...draftsRef.current, [flaggedQuestionNumber]: draft };
    setDrafts(draftsRef.current);
  }, [flaggedQuestionNumber, question]);

  const queueSave = (number: number, draft: AnswerDraft) => {
    dirtyDrafts.current.set(number, draft);
    failedDrafts.current.delete(number);
    pendingSaves.current = pendingSaves.current.then(async () => {
      if (forceSubmitted.current) return;
      try {
        await saveAnswer.mutateAsync(draft);
        if (dirtyDrafts.current.get(number) === draft) dirtyDrafts.current.delete(number);
      } catch {
        if (dirtyDrafts.current.get(number) === draft) failedDrafts.current.add(number);
        if (!forceSubmitted.current) {
          toast.error('Answer could not be saved. Your work is still here; try submitting again.');
        }
      }
    });
  };

  const updateDraft = (changes: Partial<AnswerPayload>) => {
    if (!question || submitting.current || forceSubmitted.current) return;
    const existing = draftsRef.current[flaggedQuestionNumber];
    const draft: AnswerDraft = {
      questionId: question.id,
      payload: {
        answer: existing?.payload.answer ?? '',
        answerParts: existing?.payload.answerParts ?? [],
        flaggedForReview: existing?.payload.flaggedForReview ?? false,
        pictureDrawing: existing?.payload.pictureDrawing,
        ...changes,
      },
    };
    draftsRef.current = { ...draftsRef.current, [flaggedQuestionNumber]: draft };
    setDrafts(draftsRef.current);
    queueSave(flaggedQuestionNumber, draft);
  };

  const submitWhenSaved = async () => {
    if (submitting.current || forceSubmitted.current) return;
    submitting.current = true;
    setIsSubmitting(true);
    await pendingSaves.current;
    if (forceSubmitted.current) return;
    if (dirtyDrafts.current.size > 0) {
      toast.error('Some answers are not saved. Submit again to retry.');
      submitting.current = false;
      setIsSubmitting(false);
      return;
    }
    submitExam.mutate(undefined, {
      onSuccess: () => toast.success('Exam submitted successfully.'),
      onError: (e: Error) => {
        submitting.current = false;
        setIsSubmitting(false);
        toast.error(e.message || 'Failed to submit exam.');
      },
    });
    setShowSubmitModal(false);
  };

  const retryAndSubmit = () => {
    if (submitting.current || forceSubmitted.current || questionNavigationInProgress.current) return;
    failedDrafts.current.forEach((number) => {
      const draft = dirtyDrafts.current.get(number);
      if (draft) queueSave(number, draft);
    });
    void submitWhenSaved();
  };

  if (sessionLoading) {
    return (
      <StudentManExamLayout
        pageAccentClass="from-[#f7fafc] to-[#e9eef6]"
        contentSlot={
          <>
            <Skeleton width="45%" height={28} className="mb-3" />
            <Skeleton width="30%" height={18} className="mb-8" />
            <Skeleton width="100%" height={460} />
          </>
        }
      />
    );
  }
  if (!session) return <Alert severity="error">Exam session not found.</Alert>;

  // Utility to strip leading option prefixes like "A.", "B/", etc.
  const stripOptionPrefix = (text: string): string =>
    text.replace(/^[A-Da-d][./、]\s*/u, '').trim();

  // Map string[] options from API to QuestionOption[] and strip prefix
  const mappedOptions: QuestionOption[] | undefined = question?.options?.map(
    (raw: string, i: number) => {
      if (!raw) return { key: String.fromCharCode(65 + i), text: '' };
      const imgIdx = raw.indexOf('data:image/');
      if (imgIdx === -1) {
        return {
          key: String.fromCharCode(65 + i), // A, B, C, D...
          text: stripOptionPrefix(raw),
        };
      }
      const textPart = raw.substring(0, imgIdx).trim();
      const imagePart = raw.substring(imgIdx).trim();
      return {
        key: String.fromCharCode(65 + i),
        text: stripOptionPrefix(textPart),
        imageBase64: imagePart || undefined,
      };
    },
  );

  const navigateToQuestion = async (number: number, updateSelection: () => void) => {
    if (questionNavigationInProgress.current || submitting.current || forceSubmitted.current) return;
    questionNavigationInProgress.current = true;
    setQuestionNavigationPending(true);
    try {
      await queryClient.ensureQueryData({
        queryKey: ['session', sessionId, 'question', number],
        queryFn: () => sessionService.getQuestion(sessionId, number),
      });
      if (!forceSubmitted.current) updateSelection();
    } catch {
      if (!forceSubmitted.current) toast.error('Failed to load question. Please try again.');
    } finally {
      questionNavigationInProgress.current = false;
      setQuestionNavigationPending(false);
    }
  };
  return (
    <>
      <StudentManExamLayout
        headerClass={examLayoutTheme.headerClass}
        headerSlot={
          <StudentManExamHeader
            brandName={examLayoutTheme.brandTitle}
            remainingSeconds={displayRemaining ?? 0}
            currentQuestion={flaggedQuestionNumber}
            totalQuestions={totalQuestions}
          />
        }
        contentSlot={
          <>
            <Card
              className={cn(
                'w-full p-3 sm:p-6 md:p-8 flex flex-col exam-question-card relative z-10 transition-colors',
                examLayoutTheme.isElementary
                  ? 'rounded-3xl border-2 border-amber-200/90 bg-white/95 dark:bg-gray-800/95 shadow-[0_4px_0_#cbd5e1]'
                  : 'rounded-2xl border border-gray-200 bg-white dark:bg-gray-800 shadow-sm',
              )}
            >
              {questionLoading ? (
                <StudentManQuestionPanel
                  questionNumber={flaggedQuestionNumber}
                  questionText=""
                  questionType="MCQ"
                  options={[]}
                  selectedAnswer=""
                  isLoading
                  onAnswerChange={() => {}}
                />
              ) : question ? (
                <StudentManQuestionPanel
                  questionNumber={flaggedQuestionNumber}
                  subject={examLayoutTheme.subject}
                  gradeLevel={
                    gradeLevelTag ||
                    (examLayoutTheme.gradeNumber
                      ? `Grade ${examLayoutTheme.gradeNumber}`
                      : undefined)
                  }
                  questionText={question.content}
                  questionStem={question.stem}
                  questionType={question.type}
                  options={mappedOptions}
                  questionParts={question.questionParts}
                  selectedAnswer={drafts[flaggedQuestionNumber]?.payload.answer ?? ''}
                  selectedAnswerParts={drafts[flaggedQuestionNumber]?.payload.answerParts ?? []}
                  isFlagged={flaggedMap[flaggedQuestionNumber] ?? false}
                  disabled={questionNavigationPending || isSubmitting}
                  onFlag={
                    questionNavigationPending || isSubmitting
                      ? undefined
                      : () => {
                          const next = !flaggedMap[flaggedQuestionNumber];
                          const updateFlag = () => updateDraft({ flaggedForReview: next });
                          if (inReviewFlagged && !next) {
                            const remaining = flaggedNumbers.filter(
                              (number) => number !== flaggedQuestionNumber,
                            );
                            if (remaining.length > 0) {
                              const index = Math.min(activeFlaggedIndex, remaining.length - 1);
                              void navigateToQuestion(remaining[index], () => {
                                setFlaggedReviewIndex(index);
                                updateFlag();
                              });
                            } else {
                              setCurrentQuestion(flaggedQuestionNumber);
                              setReviewFlaggedMode(false);
                              updateFlag();
                            }
                          } else {
                            updateFlag();
                          }
                        }
                  }
                  onAnswerChange={(answer: string) => {
                    updateDraft({ answer, answerParts: [] });
                  }}
                  onAnswerPartsChange={(parts: AnswerPart[]) => {
                    const promptsByKey = Object.fromEntries(
                      (question.questionParts ?? []).map((part) => [part.key, part.prompt]),
                    );
                    const serialized = serializeAnswerParts(parts, promptsByKey);
                    updateDraft({ answer: serialized, answerParts: parts });
                  }}
                  imageData={question.imageData}
                  coloringEnabled={question.coloringEnabled}
                  pictureDrawing={
                    drafts[flaggedQuestionNumber]?.payload.pictureDrawing ?? { strokes: [] }
                  }
                  onPictureDrawingChange={(pictureDrawing) => updateDraft({ pictureDrawing })}
                />
              ) : null}

              <Divider className="my-6" />

              <StudentManExamNavigationBar
                canGoPrev={
                  !questionNavigationPending && !isSubmitting &&
                  (inReviewFlagged ? activeFlaggedIndex > 0 : flaggedQuestionNumber > 1)
                }
                canGoNext={
                  !questionNavigationPending && !isSubmitting &&
                  (inReviewFlagged
                    ? activeFlaggedIndex < flaggedNumbers.length - 1
                    : flaggedQuestionNumber < totalQuestions)
                }
                isLastQuestion={
                  inReviewFlagged
                    ? activeFlaggedIndex === flaggedNumbers.length - 1
                    : flaggedQuestionNumber === totalQuestions
                }
                flaggedCount={flaggedNumbers.length}
                onPrevious={() => {
                  if (inReviewFlagged) {
                    const index = Math.max(0, activeFlaggedIndex - 1);
                    void navigateToQuestion(flaggedNumbers[index], () =>
                      setFlaggedReviewIndex(index),
                    );
                  } else {
                    const number = Math.max(1, currentQuestion - 1);
                    void navigateToQuestion(number, () => setCurrentQuestion(number));
                  }
                }}
                onNext={() => {
                  if (inReviewFlagged) {
                    const index = Math.min(flaggedNumbers.length - 1, activeFlaggedIndex + 1);
                    void navigateToQuestion(flaggedNumbers[index], () =>
                      setFlaggedReviewIndex(index),
                    );
                  } else {
                    const number = Math.min(totalQuestions, currentQuestion + 1);
                    void navigateToQuestion(number, () => setCurrentQuestion(number));
                  }
                }}
                onSubmit={() => {
                  if (!questionNavigationInProgress.current && !submitting.current) {
                    setShowSubmitModal(true);
                  }
                }}
                onReviewFlagged={
                  !questionNavigationPending && !isSubmitting && !inReviewFlagged && flaggedNumbers.length > 0
                    ? () => {
                        void navigateToQuestion(flaggedNumbers[0], () => {
                          setReviewFlaggedMode(true);
                          setFlaggedReviewIndex(0);
                        });
                      }
                    : undefined
                }
              />
            </Card>
          </>
        }
        sidebarSlot={
          <>
            {examLayoutTheme.isElementary && totalQuestions > 0 && (
              <ExamIntegrityStudentQuestTrail
                totalQuestions={totalQuestions}
                currentQuestion={flaggedQuestionNumber}
                answeredCount={answeredCount}
                answeredMap={answeredMap}
                flaggedMap={flaggedMap}
                onSelectQuestion={(qNum) => {
                  if (inReviewFlagged) {
                    const fIdx = flaggedNumbers.indexOf(qNum);
                    if (fIdx !== -1)
                      void navigateToQuestion(qNum, () => setFlaggedReviewIndex(fIdx));
                  } else {
                    void navigateToQuestion(qNum, () => setCurrentQuestion(qNum));
                  }
                }}
              />
            )}
            <StudentManFlaggedSidebar
              flaggedMap={flaggedMap}
              totalQuestions={totalQuestions}
              currentQuestion={flaggedQuestionNumber}
              onJumpTo={(q) => {
                if (inReviewFlagged) {
                  const idx = flaggedNumbers.indexOf(q);
                  if (idx !== -1) void navigateToQuestion(q, () => setFlaggedReviewIndex(idx));
                } else {
                  void navigateToQuestion(q, () => setCurrentQuestion(q));
                }
              }}
            />
          </>
        }
      />
      <StudentManSubmitModal
        open={showSubmitModal}
        answeredCount={answeredCount}
        totalCount={totalQuestions}
        onBack={() => setShowSubmitModal(false)}
        onFinalSubmit={retryAndSubmit}
      />
    </>
  );
};

export default ExamPage;
