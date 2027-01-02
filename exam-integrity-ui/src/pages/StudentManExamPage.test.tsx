import React from 'react';
import '@testing-library/jest-dom';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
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
  useQuestion: (_sessionId: string, number: number) => ({
    data: mockQuestion(number),
    isLoading: false,
  }),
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

beforeEach(() => {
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
  mockQuestion.mockReturnValue({
    id: 'question-1',
    questionNumber: 1,
    content: 'What is two plus two?',
    type: 'MCQ',
    points: 1,
    options: ['A. Four', 'B. Five'],
    truncated: false,
  });
});

it('keeps elementary exam questions visible without decorative banners or tips', () => {
  const queryClient = new QueryClient();
  render(
    <QueryClientProvider client={queryClient}>
      <StudentManExamPage />
    </QueryClientProvider>,
  );

  expect(screen.getByText('What is two plus two?')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: /next/i })).toBeInTheDocument();
  expect(screen.queryByText(/Friendly Guardian Active/i)).not.toBeInTheDocument();
  expect(screen.queryByText(/Your Exam Buddy/i)).not.toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
  expect(screen.getByRole('button', { name: 'Unflag' })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  expect(screen.getByRole('button', { name: 'Submit Exam' })).toBeInTheDocument();
});

it('shows coloring tools and restores a saved picture response', () => {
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

  expect(screen.getByRole('toolbar', { name: 'Picture coloring tools' })).toBeInTheDocument();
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
  fireEvent.change(screen.getByRole('textbox'), { target: { value: 'Blue sky' } });
  fireEvent.click(screen.getByRole('button', { name: 'Clear' }));
  await waitFor(() => expect(mockSaveAnswer).toHaveBeenCalledTimes(1));
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  fireEvent.click(screen.getByRole('button', { name: 'Submit Exam' }));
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
  fireEvent.change(screen.getByRole('textbox'), { target: { value: 'My answer' } });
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
  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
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
    const surface = screen.getByLabelText('Draw on question image');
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
    expect(screen.getByText('Another question')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Submit Exam' }));
    expect(within(screen.getByRole('dialog')).getByText('1 / 2')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Back' }));
    fireEvent.click(screen.getByRole('button', { name: 'Previous' }));
    expect(
      screen.getByLabelText('Draw on question image').querySelector('circle'),
    ).toBeInTheDocument();
  } finally {
    Object.defineProperty(window, 'PointerEvent', {
      configurable: true,
      value: originalPointerEvent,
    });
  }
});

it('keeps a valid question visible when the last reviewed flag is cleared', () => {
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
  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  fireEvent.click(screen.getByRole('button', { name: 'Flag' }));
  fireEvent.click(screen.getByRole('button', { name: 'Review Flagged (2)' }));
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  fireEvent.click(screen.getByRole('button', { name: 'Unflag' }));
  expect(screen.getByText('Question content 1')).toBeInTheDocument();
});
