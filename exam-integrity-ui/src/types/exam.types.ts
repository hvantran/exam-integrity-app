/** FE-02: UI-level types matching BE DTOs. */

export type QuestionType = 'MCQ' | 'ESSAY_SHORT' | 'ESSAY_LONG';

export interface QuestionOption {
  label: string;
  text: string;
}

export interface QuestionPart {
  key: string;
  prompt: string;
}

export interface AnswerPart {
  key: string;
  answer: string;
}

export interface PictureDrawing {
  strokes: {
    color: string;
    width: number;
    points: { x: number; y: number }[];
  }[];
}

export interface RubricDTO {
  keywords?: string[];
  expectedSteps?: string[];
  finalAnswer?: string;
  modelAnswer?: string;
  formatChecks?: string[];
}

export interface QuestionSummaryDTO {
  id: string;
  bankItemId?: string;
  questionNumber: number;
  content: string;
  stem?: string;
  type: QuestionType;
  points: number;
  options?: string[];
  questionParts?: QuestionPart[];
  truncated: boolean;
  imageData?: string;
  coloringEnabled?: boolean;
  savedAnswer?: AnswerPayload | null;
}

export interface DraftQuestionDTO {
  id: string;
  questionNumber: number;
  content: string;
  rawText?: string;
  stem?: string;
  type?: QuestionType;
  points: number;
  options?: string[];
  questionParts?: QuestionPart[];
  correctAnswer?: string;
  rubric?: RubricDTO;
  truncated: boolean;
  ocrConfidence?: number;
  parserConfidence: number;
  imageData?: string; // Optional Base64 Data URI for the question image
  coloringEnabled?: boolean;
  pageNumber?: number;
  parserWarnings?: string[];
  reviewStatus: 'PENDING' | 'APPROVED' | 'CORRECTED' | 'EXCLUDED';
}

export interface ExamDTO {
  id: string;
  title: string;
  durationSeconds: number;
  totalPoints: number;
  questionCount: number;
  tags?: string[];
  questions?: QuestionSummaryDTO[];
  status?: string;
  grade?: number;
}

export interface SyncExamQuestionsSummaryDTO {
  examId: string;
  totalQuestions: number;
  syncedCount: number;
  unlinkedCount: number;
  missingBankItemIds: string[];
  updatedExam: ExamDTO;
}

export interface ExamDraftSummaryDTO {
  draftId?: string;
  title?: string;
  originalFilename: string;
  pdfType?: string;
  ocrUsed: boolean;
  documentOcrConfidence?: number;
  totalQuestions: number;
  flaggedQuestionCount: number;
  hasPointMismatch: boolean;
  totalPoints: number;
  detectedPointsSum: number;
  tags?: string[];
  status: string;
  uploadedAt?: string;
  uploadedBy?: string;
}

export interface DraftQuestionEditCommand {
  content?: string;
  type?: QuestionType;
  points?: number;
  options?: string[];
  correctAnswer?: string;
  rubric?: RubricDTO;
  imageData?: string; // Optional Base64 Data URI for the question image
  coloringEnabled?: boolean;
  reviewStatus?: 'APPROVED' | 'CORRECTED' | 'EXCLUDED';
  teacherNotes?: string;
}

export interface ExamDraftPublishCommand {
  title: string;
  durationSeconds: number;
  tags?: string[];
  reviewNotes?: string;
}

export interface CreateExamFromBankCommand {
  title: string;
  durationSeconds: number;
  tags?: string[];
  reviewNotes?: string;
  /** When set, the backend uses these exact bank item IDs and ignores mcq/essay counts. */
  selectedQuestionIds?: string[];
  mcqCount: number;
  essayShortCount: number;
  essayLongCount: number;
}

export interface UpdateExamQuestionsFromBankCommand {
  selectedQuestionIds: string[];
}

export interface SessionDTO {
  sessionId: string;
  examId: string;
  studentId: string;
  status: 'ACTIVE' | 'SUBMITTED' | 'FORCE_SUBMITTED' | 'FLAGGED';
  startedAt?: string;
  remainingSeconds: number;
}

export interface AnswerPayload {
  answer: string;
  flaggedForReview: boolean;
  answerParts?: AnswerPart[];
  pictureDrawing?: PictureDrawing | null;
}

export type ScoreStatus =
  | 'CORRECT'
  | 'INCORRECT'
  | 'PARTIAL'
  | 'SELF_GRADE_REQUIRED'
  | 'PENDING_ESSAY'
  | 'INCOMPLETE_QUESTION'
  | 'MULTIPLE_ANSWERS_FLAG';

export interface ScoreDTO {
  questionId: string;
  questionNumber: number;
  earnedPoints: number;
  maxPoints: number;
  status: ScoreStatus;
  questionType?: QuestionType;
  questionText?: string;
  studentAnswer?: string;
  correctAnswer?: string;
  explanation?: string;
  scoreBreakdownJson?: string;
  questionImageData?: string | null;
  pictureDrawing?: PictureDrawing | null;
}

export interface SessionResultSummaryDTO {
  sessionId: string;
  examId: string;
  examTitle: string;
  studentId: string;
  status: SessionDTO['status'];
  submittedAt?: string;
  totalEarned: number;
  totalMax: number;
  finalScore10: number;
  pendingEssayCount: number;
  starsEarned?: number;
}

export interface TeacherScoreUpdatePayload {
  earnedPoints: number;
  explanation?: string;
}

export interface ReviewDashboardDTO {
  sessionId: string;
  totalEarned: number;
  totalMax: number;
  finalScore10: number;
  missedQuestionNumbers?: number[];
  scores: ScoreDTO[];
}

/** Alias for ReviewDashboardDTO — used by ReviewDashboard organism */
export type ReviewDashboard = ReviewDashboardDTO;

/** Alias for ScoreDTO — used by CorrectionCard molecule */
export type ScoreResult = ScoreDTO;

export interface TimerTickMessage {
  type: 'TICK' | 'FORCE_SUBMIT';
  remaining?: number;
}

export interface QuestionBankPageDTO {
  content: DraftQuestionDTO[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}
