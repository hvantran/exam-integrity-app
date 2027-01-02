import React from 'react';
import '@testing-library/jest-dom';
import { render, screen, fireEvent } from '@testing-library/react';
import TeacherManScoringPage from './TeacherManScoringPage';
import { useAuth } from '../context/AuthContext';
import { useNavDockMode } from '../hooks/useNavDockMode';
import {
  useReviewDashboard,
  useTeacherScore,
  useTeacherScoringQueue,
  useMarkAllIncorrect,
} from '../hooks/useReviewDashboard';

const mockNavigate = jest.fn();

jest.mock('react-router-dom', () => ({
  ...jest.requireActual('react-router-dom'),
  useNavigate: () => mockNavigate,
}));

jest.mock('../context/AuthContext', () => ({
  useAuth: jest.fn(),
}));

jest.mock('../hooks/useNavDockMode', () => ({
  useNavDockMode: jest.fn(),
  TEACHER_NAV_DOCK_STORAGE_KEY: 'test_dock_key',
}));

jest.mock('../hooks/useReviewDashboard', () => ({
  useTeacherScoringQueue: jest.fn(),
  useReviewDashboard: jest.fn(),
  useTeacherScore: jest.fn(),
  useMarkAllIncorrect: jest.fn(),
}));

jest.mock('react-toastify', () => ({
  toast: {
    success: jest.fn(),
    error: jest.fn(),
  },
}));

describe('TeacherManScoringPage', () => {
  const mockMutate = jest.fn();
  const mockMarkAllMutate = jest.fn();

  beforeEach(() => {
    jest.clearAllMocks();
    (useAuth as jest.Mock).mockReturnValue({
      displayName: 'Teacher User',
      logout: jest.fn(),
    });
    (useNavDockMode as jest.Mock).mockReturnValue(['pinned', jest.fn()]);
    (useTeacherScore as jest.Mock).mockReturnValue({
      mutate: mockMutate,
      isPending: false,
    });
    (useMarkAllIncorrect as jest.Mock).mockReturnValue({
      mutate: mockMarkAllMutate,
      isPending: false,
    });
    (useTeacherScoringQueue as jest.Mock).mockReturnValue({
      data: [
        {
          sessionId: 'session-123',
          examTitle: 'Midterm Exam',
          studentId: 'student-456',
          pendingEssayCount: 1,
          totalEarned: 5,
          totalMax: 10,
          submittedAt: '2026-10-17T08:00:00Z',
        },
      ],
      isLoading: false,
    });
    (useReviewDashboard as jest.Mock).mockReturnValue({
      data: {
        sessionId: 'session-123',
        examTitle: 'Midterm Exam',
        finalScore10: 5.0,
        scores: [
          {
            questionId: 'q-essay-1',
            questionNumber: 1,
            questionText: 'Explain photosynthesis.',
            questionType: 'ESSAY',
            earnedPoints: 2.5,
            maxPoints: 5.0,
            studentAnswer: 'Plants make food with sunlight.',
            correctAnswer: 'Plants convert solar energy into chemical energy.',
            status: 'PENDING_REVIEW',
            explanation: '',
          },
        ],
      },
      isLoading: false,
    });
  });

  it('renders essay question and scoring buttons', () => {
    render(<TeacherManScoringPage />);

    expect(screen.getByText('Essay Scoring')).toBeInTheDocument();
    expect(screen.getByText('Question 1')).toBeInTheDocument();
    expect(screen.getByText('Explain photosynthesis.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /mark correct/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /save score/i })).toBeInTheDocument();
  });

  it('calls teacherScore.mutate with max score when Mark correct is clicked', () => {
    render(<TeacherManScoringPage />);

    const markCorrectBtn = screen.getByRole('button', { name: /mark correct/i });
    fireEvent.click(markCorrectBtn);

    expect(mockMutate).toHaveBeenCalledWith(
      {
        questionId: 'q-essay-1',
        payload: {
          earnedPoints: 5.0,
          explanation: undefined,
        },
      },
      expect.objectContaining({
        onSuccess: expect.any(Function),
        onError: expect.any(Function),
      }),
    );

    const pointsInput = screen.getByLabelText(/awarded points/i) as HTMLInputElement;
    expect(pointsInput.value).toBe('5');
  });

  it('calls teacherScore.mutate with entered score when Save score is clicked', () => {
    render(<TeacherManScoringPage />);

    const pointsInput = screen.getByLabelText(/awarded points/i);
    fireEvent.change(pointsInput, { target: { value: '4' } });

    const saveScoreBtn = screen.getByRole('button', { name: /save score/i });
    fireEvent.click(saveScoreBtn);

    expect(mockMutate).toHaveBeenCalledWith(
      {
        questionId: 'q-essay-1',
        payload: {
          earnedPoints: 4,
          explanation: undefined,
        },
      },
      expect.objectContaining({
        onSuccess: expect.any(Function),
        onError: expect.any(Function),
      }),
    );
  });

  it('calls markAllIncorrect.mutate when Mark all incorrect is confirmed', () => {
    render(<TeacherManScoringPage />);

    const markAllIncorrectBtn = screen.getByRole('button', { name: /mark all incorrect/i });
    fireEvent.click(markAllIncorrectBtn);

    expect(
      screen.getByText(/Are you sure you want to mark all student answers/i),
    ).toBeInTheDocument();

    const buttons = screen.getAllByRole('button', { name: /mark all incorrect/i });
    const dialogConfirmBtn = buttons[buttons.length - 1];
    fireEvent.click(dialogConfirmBtn);

    expect(mockMarkAllMutate).toHaveBeenCalledWith(
      undefined,
      expect.objectContaining({
        onSuccess: expect.any(Function),
        onError: expect.any(Function),
      }),
    );
  });

  it('shows a submitted drawing without editing tools', () => {
    (useReviewDashboard as jest.Mock).mockReturnValue({
      data: {
        sessionId: 'session-123',
        totalEarned: 0,
        totalMax: 5,
        finalScore10: 0,
        scores: [
          {
            questionId: 'q-essay-1',
            questionNumber: 1,
            questionText: 'Color the picture',
            questionType: 'ESSAY_SHORT',
            earnedPoints: 0,
            maxPoints: 5,
            studentAnswer: '',
            status: 'SELF_GRADE_REQUIRED',
            questionImageData: 'data:image/png;base64,abc',
            pictureDrawing: {
              strokes: [{ color: '#ef4444', width: 0.01, points: [{ x: 0.5, y: 0.5 }] }],
            },
          },
        ],
      },
      isLoading: false,
    });
    render(<TeacherManScoringPage />);
    expect(screen.getByAltText('Question')).toHaveAttribute('src', 'data:image/png;base64,abc');
    expect(
      screen.getByLabelText('Submitted picture coloring').querySelector('circle'),
    ).toBeInTheDocument();
    expect(
      screen.queryByRole('toolbar', { name: 'Picture coloring tools' }),
    ).not.toBeInTheDocument();
  });

  it('keeps the selected submission when it leaves the pending queue', () => {
    const { rerender } = render(<TeacherManScoringPage />);
    expect(useReviewDashboard).toHaveBeenLastCalledWith('session-123');

    (useTeacherScoringQueue as jest.Mock).mockReturnValue({
      data: [
        {
          sessionId: 'session-next',
          examTitle: 'Next Exam',
          studentId: 'student-next',
          pendingEssayCount: 1,
          totalEarned: 0,
          totalMax: 10,
        },
      ],
      isLoading: false,
    });
    rerender(<TeacherManScoringPage />);

    expect(useReviewDashboard).toHaveBeenLastCalledWith('session-123');
  });
});
