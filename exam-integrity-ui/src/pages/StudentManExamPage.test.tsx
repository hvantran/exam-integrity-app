import React from 'react';
import '@testing-library/jest-dom';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { toast } from 'react-toastify';
import { sessionService } from '../services/sessionService';
import type { QuestionSummaryDTO } from '../types/exam.types';
import StudentManExamPage from './StudentManExamPage';

jest.mock('react-router-dom', () => ({
  ...jest.requireActual('react-router-dom'),
  useNavigate: () => jest.fn(),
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
  useSaveAnswer: () => ({ mutate: jest.fn() }),
  useSubmitExam: () => ({ mutate: jest.fn() }),
}));
jest.mock('../hooks/useExams', () => ({
  useExam: () => ({
    data: {
      id: 'exam-1',
      title: 'Math',
      durationSeconds: 600,
      totalPoints: 2,
      questionCount: 2,
      tags: ['Grade 3', 'math'],
    },
  }),
}));
jest.mock('../context/AuthContext', () => ({
  useAuth: () => ({ effectiveGrade: 3 }),
}));
jest.mock('../hooks/useWebSocketTimer', () => ({
  useWebSocketTimer: () => ({ remaining: 600 }),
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
  jest
    .spyOn(sessionService, 'getQuestion')
    .mockImplementation(async (_, number) => (number === 1 ? firstQuestion : secondQuestion));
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
