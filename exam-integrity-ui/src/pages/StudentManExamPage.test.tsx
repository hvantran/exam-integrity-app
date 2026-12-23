import React from 'react';
import '@testing-library/jest-dom';
import { fireEvent, render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import StudentManExamPage from './StudentManExamPage';

jest.mock('@hvantran/ui-component-library', () => {
  Object.defineProperty(globalThis, 'CSS', {
    configurable: true,
    value: { supports: () => false },
  });
  return jest.requireActual('@hvantran/ui-component-library');
});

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
  useQuestion: () => ({
    data: {
      id: 'question-1',
      questionNumber: 1,
      content: 'What is two plus two?',
      type: 'MCQ',
      points: 1,
      options: ['A. Four', 'B. Five'],
      truncated: false,
    },
    isLoading: false,
  }),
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
