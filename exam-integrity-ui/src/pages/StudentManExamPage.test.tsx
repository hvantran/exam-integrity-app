import React from 'react';
import '@testing-library/jest-dom';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { toast } from 'react-toastify';
import { sessionService } from '../services/sessionService';
import type { QuestionSummaryDTO } from '../types/exam.types';
import StudentManExamPage from './StudentManExamPage';

const mockQuestion = jest.fn();
const mockSaveAnswer = jest.fn().mockResolvedValue(undefined);
const mockSubmit = jest.fn();
const mockNavigate = jest.fn();
const mockError = jest.fn();
let mockForceSubmit: () => void = () => {};
const mockExam = jest.fn();

jest.mock('react-router-dom', () => ({
  ...jest.requireActual('react-router-dom'),
  useNavigate: () => mockNavigate,
  useParams: () => ({ sessionId: 'session-1' }),
}));

jest.mock('../hooks/useSession', () => ({
  useSession: () => ({
    data: {
      sessionId: 'session-1',
      examId: 'exam-1',
      studentId: 'student-1',
      status: 'ACTIVE',
      remainingSeconds: 600,
    },
    isLoading: false,
  }),
  useQuestion: jest.requireActual('../hooks/useSession').useQuestion,
  useSaveAnswer: () => ({ mutate: mockSaveAnswer, mutateAsync: mockSaveAnswer }),
  useSubmitExam: () => ({ mutate: mockSubmit }),
}));
jest.mock('../hooks/useExams', () => ({
  useExam: () => ({ data: mockExam() }),
}));
jest.mock('react-toastify', () => ({
  toast: { error: (...args: unknown[]) => mockError(...args), success: jest.fn() },
}));
jest.mock('../context/AuthContext', () => ({
  useAuth: () => ({ effectiveGrade: 3 }),
}));
jest.mock('../hooks/useWebSocketTimer', () => ({
  useWebSocketTimer: (_sessionId: string, onForceSubmit: () => void) => {
    mockForceSubmit = onForceSubmit;
    return { remaining: 600 };
  },
}));
jest.mock('../hooks/useProctor', () => ({ useProctor: jest.fn() }));
jest.mock('../hooks/useEquippedCompanion', () => ({
  useEquippedCompanion: () => ({ companion: null }),
}));

const firstQuestion: QuestionSummaryDTO = {
  id: 'question-1',
  questionNumber: 1,
  content: 'What is two plus two?',
  type: 'MCQ',
  points: 1,
  options: ['A. Four', 'B. Five'],
  truncated: false,
};

const secondQuestion: QuestionSummaryDTO = {
  ...firstQuestion,
  id: 'question-2',
  questionNumber: 2,
  content: 'What is three plus three?',
};

beforeEach(() => {
  mockQuestion.mockReset();
  mockSaveAnswer.mockReset().mockResolvedValue(undefined);
  mockSubmit.mockClear();
  mockNavigate.mockClear();
  mockError.mockClear();
  mockExam.mockReturnValue({
    id: 'exam-1',
    title: 'Math',
    durationSeconds: 600,
    totalPoints: 2,
    questionCount: 2,
    tags: ['Grade 3', 'math'],
  });
  mockQuestion.mockImplementation((number: number) => number === 1 ? firstQuestion : secondQuestion);
  jest.spyOn(sessionService, 'getQuestion').mockImplementation(async (_, number) => mockQuestion(number));
});

afterEach(() => jest.restoreAllMocks());

it('keeps elementary exam questions visible without decorative banners or tips', async () => {
  const queryClient = new QueryClient();
  render(
    <QueryClientProvider client={queryClient}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );

  expect(await screen.findByText('What is two plus two?')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: /next/i })).toBeInTheDocument();
  expect(screen.queryByText(/Friendly Guardian Active/i)).not.toBeInTheDocument();
  expect(screen.queryByText(/Your Exam Buddy/i)).not.toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
  expect(screen.getByRole('button', { name: 'Unflag' })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  expect(await screen.findByRole('button', { name: 'Submit Exam' })).toBeInTheDocument();
});

it('keeps the current question visible until the next question has loaded', async () => {
  let resolveNext!: (question: QuestionSummaryDTO) => void;
  jest.spyOn(sessionService, 'getQuestion').mockImplementation((_, number) =>
    number === 1
      ? Promise.resolve(firstQuestion)
      : new Promise((resolve) => {
          resolveNext = resolve;
        }),
  );
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={queryClient}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );

  await screen.findByText('What is two plus two?');
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  expect(screen.getByText('What is two plus two?')).toBeInTheDocument();
  expect(screen.queryByText('What is three plus three?')).not.toBeInTheDocument();

  await act(async () => resolveNext(secondQuestion));
  expect(await screen.findByText('What is three plus three?')).toBeInTheDocument();
});

it('keeps the current question and reports a failed navigation', async () => {
  jest
    .spyOn(sessionService, 'getQuestion')
    .mockImplementation((_, number) =>
      number === 1 ? Promise.resolve(firstQuestion) : Promise.reject(new Error('Network error')),
    );
  const errorToast = jest.spyOn(toast, 'error').mockImplementation(jest.fn());
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={queryClient}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );

  await screen.findByText('What is two plus two?');
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  await waitFor(() => expect(screen.getByRole('button', { name: 'Next' })).toBeEnabled());
  expect(screen.getByText('What is two plus two?')).toBeInTheDocument();
  expect(errorToast).toHaveBeenCalledWith('Failed to load question. Please try again.');
});

it('loads the selected question when reviewing flagged questions', async () => {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={queryClient}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );

  await screen.findByText('What is two plus two?');
  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  await screen.findByText('What is three plus three?');
  fireEvent.click(screen.getByRole('button', { name: 'Review Flagged (1)' }));
  expect(await screen.findByText('What is two plus two?')).toBeInTheDocument();
});

it('keeps a valid question visible when removing flags during review', async () => {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={queryClient}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );

  await screen.findByText('What is two plus two?');
  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  await screen.findByText('What is three plus three?');
  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
  fireEvent.click(screen.getByRole('button', { name: 'Review Flagged (2)' }));
  await screen.findByText('What is two plus two?');
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  await screen.findByText('What is three plus three?');
  fireEvent.click(screen.getByRole('button', { name: 'Unflag' }));
  expect(await screen.findByText('What is two plus two?')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Unflag' }));
  expect(screen.getByText('What is two plus two?')).toBeInTheDocument();
});

it('shows coloring tools and restores a saved picture response', async () => {
  mockQuestion.mockReturnValue({
    id: 'question-1',
    questionNumber: 1,
    content: 'Color the picture',
    type: 'ESSAY_SHORT',
    points: 1,
    truncated: false,
    imageData: 'data:image/png;base64,abc',
    coloringEnabled: true,
    savedAnswer: {
      answer: '',
      flaggedForReview: true,
      pictureDrawing: {
        strokes: [{ color: '#ef4444', width: 0.01, points: [{ x: 0.5, y: 0.5 }] }],
      },
    },
  });

  render(
    <QueryClientProvider client={new QueryClient()}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );

  expect(await screen.findByRole('toolbar', { name: 'Picture coloring tools' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Undo' })).toBeEnabled();
  expect(
    screen.getByLabelText('Draw on question image').querySelector('circle'),
  ).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Unflag' })).toBeInTheDocument();
});

it('saves text and drawing in order, and waits before submitting', async () => {
  let finishSave: () => void = () => {};
  mockSaveAnswer.mockImplementationOnce(
    () =>
      new Promise<void>((resolve) => {
        finishSave = resolve;
      }),
  );
  mockQuestion.mockReturnValue({
    id: 'question-1',
    questionNumber: 1,
    content: 'Color the picture',
    type: 'ESSAY_SHORT',
    points: 1,
    truncated: false,
    imageData: 'data:image/png;base64,abc',
    coloringEnabled: true,
    savedAnswer: {
      answer: '',
      flaggedForReview: false,
      pictureDrawing: {
        strokes: [{ color: '#ef4444', width: 0.01, points: [{ x: 0.5, y: 0.5 }] }],
      },
    },
  });

  render(
    <QueryClientProvider client={new QueryClient()}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );
  fireEvent.change(await screen.findByRole('textbox'), { target: { value: 'Blue sky' } });
  fireEvent.click(screen.getByRole('button', { name: 'Clear' }));
  await waitFor(() => expect(mockSaveAnswer).toHaveBeenCalledTimes(1));
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Submit Exam' }));
  fireEvent.click(screen.getByRole('button', { name: 'Submit' }));
  expect(mockSubmit).not.toHaveBeenCalled();

  await act(async () => {
    finishSave();
  });
  await waitFor(() => expect(mockSubmit).toHaveBeenCalledTimes(1));
  expect(mockSaveAnswer).toHaveBeenLastCalledWith({
    questionId: 'question-1',
    payload: expect.objectContaining({
      answer: 'Blue sky',
      flaggedForReview: false,
      pictureDrawing: { strokes: [] },
    }),
  });
});

it('retains failed work and blocks submission until retry succeeds', async () => {
  mockExam.mockReturnValue({ id: 'exam-1', questionCount: 1, tags: ['Grade 3'] });
  mockSaveAnswer.mockRejectedValue(new Error('Network error'));
  mockQuestion.mockReturnValue({
    id: 'question-1',
    questionNumber: 1,
    content: 'Write',
    type: 'ESSAY_SHORT',
    points: 1,
    truncated: false,
  });
  render(
    <QueryClientProvider client={new QueryClient()}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );
  fireEvent.change(await screen.findByRole('textbox'), { target: { value: 'My answer' } });
  await waitFor(() => expect(mockError).toHaveBeenCalled());
  fireEvent.click(screen.getByRole('button', { name: 'Submit Exam' }));
  fireEvent.click(screen.getByRole('button', { name: 'Submit' }));
  await waitFor(() => expect(mockSaveAnswer).toHaveBeenCalledTimes(2));
  await waitFor(() => expect(mockError).toHaveBeenCalledTimes(3));
  expect(mockSubmit).not.toHaveBeenCalled();
  expect(screen.getByRole('textbox')).toHaveValue('My answer');

  mockSaveAnswer.mockResolvedValue(undefined);
  fireEvent.click(screen.getByRole('button', { name: 'Submit' }));
  await waitFor(() => expect(mockSubmit).toHaveBeenCalledTimes(1));
});

it('leaves immediately on timer expiry even while a save is pending', async () => {
  mockSaveAnswer.mockImplementation(() => new Promise<void>(() => {}));
  render(
    <QueryClientProvider client={new QueryClient()}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );
  fireEvent.click(await screen.findByRole('button', { name: 'Flag' }));
  await waitFor(() => expect(mockSaveAnswer).toHaveBeenCalledTimes(1));
  act(() => mockForceSubmit());
  expect(mockNavigate).toHaveBeenCalledWith('/my-exams', { replace: true });
  expect(mockSubmit).not.toHaveBeenCalled();
});

it('preserves a drawn stroke when navigating away and back', async () => {
  const originalPointerEvent = window.PointerEvent;
  class TestPointerEvent extends MouseEvent {
    pointerId = 1;
    pointerType = 'mouse';
  }
  Object.defineProperty(window, 'PointerEvent', { configurable: true, value: TestPointerEvent });
  mockQuestion.mockImplementation((number: number) =>
    number === 1
      ? {
          id: 'question-1',
          questionNumber: 1,
          content: 'Color the picture',
          type: 'ESSAY_SHORT',
          points: 1,
          truncated: false,
          imageData: 'data:image/png;base64,abc',
          coloringEnabled: true,
        }
      : {
          id: 'question-2',
          questionNumber: 2,
          content: 'Another question',
          type: 'ESSAY_SHORT',
          points: 1,
          truncated: false,
        },
  );
  try {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <StudentManExamPage />
      </QueryClientProvider>,
    );
    const surface = await screen.findByLabelText('Draw on question image');
    jest.spyOn(surface, 'getBoundingClientRect').mockReturnValue({
      left: 0,
      top: 0,
      width: 100,
      height: 100,
      right: 100,
      bottom: 100,
      x: 0,
      y: 0,
      toJSON: () => ({}),
    });
    fireEvent.pointerDown(surface, { clientX: 25, clientY: 75 });
    fireEvent.pointerUp(surface, { clientX: 25, clientY: 75 });
    await waitFor(() =>
      expect(mockSaveAnswer).toHaveBeenCalledWith(
        expect.objectContaining({
          payload: expect.objectContaining({
            pictureDrawing: {
              strokes: [{ color: '#ef4444', width: 0.01, points: [{ x: 0.25, y: 0.75 }] }],
            },
          }),
        }),
      ),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('Another question')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Submit Exam' }));
    expect(within(screen.getByRole('dialog')).getByText('1 / 2')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Back' }));
    fireEvent.click(screen.getByRole('button', { name: 'Previous' }));
    expect(
      (await screen.findByLabelText('Draw on question image')).querySelector('circle'),
    ).toBeInTheDocument();
  } finally {
    Object.defineProperty(window, 'PointerEvent', {
      configurable: true,
      value: originalPointerEvent,
    });
  }
});

it('does not carry an unfinished stroke to the next picture', async () => {
  const originalPointerEvent = window.PointerEvent;
  class TestPointerEvent extends MouseEvent {
    pointerId = 1;
    pointerType = 'mouse';
  }
  Object.defineProperty(window, 'PointerEvent', { configurable: true, value: TestPointerEvent });
  mockQuestion.mockImplementation((number: number) => ({
    id: `question-${number}`,
    questionNumber: number,
    content: `Color picture ${number}`,
    type: 'ESSAY_SHORT',
    points: 1,
    truncated: false,
    imageData: 'data:image/png;base64,abc',
    coloringEnabled: true,
  }));
  try {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <StudentManExamPage />
      </QueryClientProvider>,
    );
    const surface = await screen.findByLabelText('Draw on question image');
    jest.spyOn(surface, 'getBoundingClientRect').mockReturnValue({
      left: 0, top: 0, width: 100, height: 100,
      right: 100, bottom: 100, x: 0, y: 0, toJSON: () => ({}),
    });
    fireEvent.pointerDown(surface, { clientX: 25, clientY: 75 });
    expect(surface.querySelector('circle')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    await screen.findByText('Color picture 2');
    const nextSurface = screen.getByLabelText('Draw on question image');
    expect(nextSurface.querySelector('circle')).not.toBeInTheDocument();
    fireEvent.pointerUp(nextSurface, { clientX: 25, clientY: 75 });
    expect(mockSaveAnswer).not.toHaveBeenCalled();
  } finally {
    Object.defineProperty(window, 'PointerEvent', { configurable: true, value: originalPointerEvent });
  }
});

it('keeps a valid question visible when the last reviewed flag is cleared', async () => {
  mockQuestion.mockImplementation((number: number) => {
    if (number !== 1 && number !== 2) return undefined;
    return {
      id: `question-${number}`,
      questionNumber: number,
      content: `Question content ${number}`,
      type: 'ESSAY_SHORT',
      points: 1,
      truncated: false,
    };
  });
  render(
    <QueryClientProvider client={new QueryClient()}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );
  fireEvent.click(await screen.findByRole('button', { name: 'Flag' }));
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  await screen.findByText('Question content 2');
  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
  fireEvent.click(screen.getByRole('button', { name: 'Review Flagged (2)' }));
  await screen.findByText('Question content 1');
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  await screen.findByText('Question content 2');
  fireEvent.click(screen.getByRole('button', { name: 'Unflag' }));
  expect(await screen.findByText('Question content 1')).toBeInTheDocument();
});
