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
import type { AnswerPart } from '../types/exam.types';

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

const hasAnswerPartsContent = (
  parts: AnswerPart[],
  promptsByKey: Record<string, string>,
): boolean =>
  parts.some((part) => toPersistedPartAnswer(part.answer, promptsByKey[part.key] ?? '').length > 0);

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
  // Store answers per question number
  const [answerMap, setAnswerMap] = useState<Record<number, string>>({});
  const [answerPartsMap, setAnswerPartsMap] = useState<Record<number, AnswerPart[]>>({});
  const [answeredMap, setAnsweredMap] = useState<Record<number, boolean>>({});
  const [flaggedMap, setFlaggedMap] = useState<Record<number, boolean>>({});
  const [questionNavigationPending, setQuestionNavigationPending] = useState(false);
  const questionNavigationInProgress = useRef(false);

  const { data: session, isLoading: sessionLoading } = useSession(sessionId);
  const flaggedNumbers = Object.entries(flaggedMap)
    .filter(([_, flagged]) => flagged)
    .map(([num]) => Number(num))
    .sort((a, b) => a - b);
  const inReviewFlagged = reviewFlaggedMode && flaggedNumbers.length > 0;
  const flaggedQuestionNumber = inReviewFlagged
    ? flaggedNumbers[flaggedReviewIndex]
    : currentQuestion;
  const { data: question, isLoading: questionLoading } = useQuestion(
    sessionId,
    flaggedQuestionNumber,
  );
  const { data: exam } = useExam(session?.examId ?? '');
  const saveAnswer = useSaveAnswer(sessionId);
  const submitExam = useSubmitExam(sessionId);

  const handleForceSubmit = useCallback(() => {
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
      queryClient.invalidateQueries({ queryKey: ['student-results'] });
      navigate('/my-exams', { replace: true });
    }
  }, [navigate, queryClient, session?.status]);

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
    if (questionNavigationInProgress.current) return;
    questionNavigationInProgress.current = true;
    setQuestionNavigationPending(true);
    try {
      await queryClient.ensureQueryData({
        queryKey: ['session', sessionId, 'question', number],
        queryFn: () => sessionService.getQuestion(sessionId, number),
      });
      updateSelection();
    } catch {
      toast.error('Failed to load question. Please try again.');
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
                  selectedAnswer={answerMap[flaggedQuestionNumber] || ''}
                  selectedAnswerParts={answerPartsMap[flaggedQuestionNumber] ?? []}
                  isFlagged={flaggedMap[flaggedQuestionNumber] ?? false}
                  disabled={questionNavigationPending}
                  onFlag={
                    questionNavigationPending
                      ? undefined
                      : () => {
                          const next = !flaggedMap[flaggedQuestionNumber];
                          const updateFlag = () => {
                            setFlaggedMap((m) => ({ ...m, [flaggedQuestionNumber]: next }));
                            saveAnswer.mutate({
                              questionId: question.id,
                              payload: {
                                answer: answerMap[flaggedQuestionNumber] || '',
                                answerParts: answerPartsMap[flaggedQuestionNumber] ?? [],
                                flaggedForReview: next,
                              },
                            });
                          };
                          if (inReviewFlagged && !next) {
                            const remaining = flaggedNumbers.filter(
                              (number) => number !== flaggedQuestionNumber,
                            );
                            if (remaining.length > 0) {
                              const index = Math.min(flaggedReviewIndex, remaining.length - 1);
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
                    setAnswerMap((m) => ({ ...m, [flaggedQuestionNumber]: answer }));
                    setAnswerPartsMap((m) => ({ ...m, [flaggedQuestionNumber]: [] }));
                    setAnsweredMap((m) => ({
                      ...m,
                      [flaggedQuestionNumber]: answer.trim().length > 0,
                    }));
                    saveAnswer.mutate({
                      questionId: question.id,
                      payload: {
                        answer,
                        answerParts: [],
                        flaggedForReview: flaggedMap[flaggedQuestionNumber] ?? false,
                      },
                    });
                  }}
                  onAnswerPartsChange={(parts: AnswerPart[]) => {
                    const promptsByKey = Object.fromEntries(
                      (question.questionParts ?? []).map((part) => [part.key, part.prompt]),
                    );
                    const serialized = serializeAnswerParts(parts, promptsByKey);
                    setAnswerPartsMap((m) => ({ ...m, [flaggedQuestionNumber]: parts }));
                    setAnswerMap((m) => ({ ...m, [flaggedQuestionNumber]: serialized }));
                    setAnsweredMap((m) => ({
                      ...m,
                      [flaggedQuestionNumber]: hasAnswerPartsContent(parts, promptsByKey),
                    }));
                    saveAnswer.mutate({
                      questionId: question.id,
                      payload: {
                        answer: serialized,
                        answerParts: parts,
                        flaggedForReview: flaggedMap[flaggedQuestionNumber] ?? false,
                      },
                    });
                  }}
                  imageData={question.imageData}
                />
              ) : null}

              <Divider className="my-6" />

              <StudentManExamNavigationBar
                canGoPrev={
                  !questionNavigationPending &&
                  (inReviewFlagged ? flaggedReviewIndex > 0 : flaggedQuestionNumber > 1)
                }
                canGoNext={
                  !questionNavigationPending &&
                  (inReviewFlagged
                    ? flaggedReviewIndex < flaggedNumbers.length - 1
                    : flaggedQuestionNumber < totalQuestions)
                }
                isLastQuestion={
                  inReviewFlagged
                    ? flaggedReviewIndex === flaggedNumbers.length - 1
                    : flaggedQuestionNumber === totalQuestions
                }
                flaggedCount={flaggedNumbers.length}
                onPrevious={() => {
                  if (inReviewFlagged) {
                    const index = Math.max(0, flaggedReviewIndex - 1);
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
                    const index = Math.min(flaggedNumbers.length - 1, flaggedReviewIndex + 1);
                    void navigateToQuestion(flaggedNumbers[index], () =>
                      setFlaggedReviewIndex(index),
                    );
                  } else {
                    const number = Math.min(totalQuestions, currentQuestion + 1);
                    void navigateToQuestion(number, () => setCurrentQuestion(number));
                  }
                }}
                onSubmit={() => setShowSubmitModal(true)}
                onReviewFlagged={
                  !questionNavigationPending && !inReviewFlagged && flaggedNumbers.length > 0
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
        onFinalSubmit={() => {
          submitExam.mutate(undefined, {
            onSuccess: () => toast.success('Exam submitted successfully.'),
            onError: (e: Error) => toast.error(e.message || 'Failed to submit exam.'),
          });
          setShowSubmitModal(false);
        }}
      />
    </>
  );
};

export default ExamPage;
