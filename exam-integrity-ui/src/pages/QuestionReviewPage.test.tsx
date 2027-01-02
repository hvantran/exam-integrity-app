import React from 'react';
import '@testing-library/jest-dom';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import QuestionReviewPage from './QuestionReviewPage';

const mockEdit = jest.fn();
const mockNavigate = jest.fn();

jest.mock('react-router-dom', () => ({
  ...jest.requireActual('react-router-dom'),
  useNavigate: () => mockNavigate,
  useParams: () => ({ draftId: 'draft-1' }),
}));
jest.mock('../hooks/useDraft', () => ({
  useDraft: () => ({
    data: {
      summary: { originalFilename: 'test.pdf', totalPoints: 1, flaggedQuestionCount: 0 },
      questions: [
        {
          id: 'question-1',
          questionNumber: 1,
          content: 'Color the circle',
          type: 'ESSAY_SHORT',
          points: 1,
          imageData: 'data:image/png;base64,abc',
          parserConfidence: 1,
          truncated: false,
          reviewStatus: 'PENDING',
        },
      ],
    },
    isLoading: false,
  }),
  useEditQuestion: () => ({ mutateAsync: mockEdit, isPending: false }),
  useRemoveQuestion: () => ({ isPending: false }),
  useAddQuestion: () => ({ isPending: false }),
}));
jest.mock('../context/AuthContext', () => ({
  useAuth: () => ({ displayName: 'Teacher', logout: jest.fn() }),
}));
jest.mock('../hooks/useNavDockMode', () => ({
  useNavDockMode: () => ['pinned', jest.fn()],
  TEACHER_NAV_DOCK_STORAGE_KEY: 'test',
}));

beforeEach(() => {
  mockEdit.mockReset();
  mockNavigate.mockReset();
});

it('saves teacher choice to enable coloring on an image question', async () => {
  mockEdit.mockResolvedValue(undefined);
  render(
    <QueryClientProvider client={new QueryClient()}>
      <QuestionReviewPage />
    </QueryClientProvider>,
  );
  fireEvent.click(screen.getByRole('checkbox', { name: /enable picture coloring/i }));
  await waitFor(() =>
    expect(mockEdit).toHaveBeenCalledWith({
      questionId: 'question-1',
      cmd: { coloringEnabled: true, reviewStatus: 'CORRECTED' },
    }),
  );
  expect(screen.getByRole('checkbox', { name: /enable picture coloring/i })).toBeChecked();
});

it('shows a save error and restores the previous choice if saving fails', async () => {
  mockEdit.mockRejectedValue(new Error('Network error'));
  render(
    <QueryClientProvider client={new QueryClient()}>
      <QuestionReviewPage />
    </QueryClientProvider>,
  );
  fireEvent.click(screen.getByRole('checkbox', { name: /enable picture coloring/i }));
  expect(await screen.findByText(/unable to save picture coloring/i)).toBeInTheDocument();
  expect(screen.getByRole('checkbox', { name: /enable picture coloring/i })).not.toBeChecked();
});

it('waits for the coloring save before opening publish', async () => {
  let resolveSave: () => void = () => {};
  mockEdit.mockImplementation(
    () =>
      new Promise<void>((resolve) => {
        resolveSave = resolve;
      }),
  );
  render(
    <QueryClientProvider client={new QueryClient()}>
      <QuestionReviewPage />
    </QueryClientProvider>,
  );
  fireEvent.click(screen.getByRole('checkbox', { name: /enable picture coloring/i }));
  fireEvent.click(screen.getByRole('button', { name: /publish exam/i }));
  expect(mockNavigate).not.toHaveBeenCalled();
  resolveSave();
  await waitFor(() =>
    expect(mockNavigate).toHaveBeenCalledWith('/teacher/drafts/draft-1/publish', expect.anything()),
  );
});

it('waits for coloring to save before removing the question image', async () => {
  let resolveSave: () => void = () => {};
  mockEdit.mockImplementationOnce(
    () =>
      new Promise<void>((resolve) => {
        resolveSave = resolve;
      }),
  );
  mockEdit.mockResolvedValue(undefined);
  render(
    <QueryClientProvider client={new QueryClient()}>
      <QuestionReviewPage />
    </QueryClientProvider>,
  );
  fireEvent.click(screen.getByRole('checkbox', { name: /enable picture coloring/i }));
  fireEvent.click(screen.getByRole('button', { name: /remove image/i }));
  expect(mockEdit).toHaveBeenCalledTimes(1);
  resolveSave();
  await waitFor(() =>
    expect(mockEdit).toHaveBeenLastCalledWith({
      questionId: 'question-1',
      cmd: { imageData: '', reviewStatus: 'CORRECTED' },
    }),
  );
});
