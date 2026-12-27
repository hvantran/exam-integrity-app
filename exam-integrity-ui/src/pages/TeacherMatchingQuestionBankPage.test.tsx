import React from 'react';
import '@testing-library/jest-dom';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import QuestionBankPage from './TeacherManQuestionBankPage';

const mockMatching = {
  leftParts: [{ id: 'l1', text: 'Cat', imageData: 'data:image/png;base64,aGVsbG8=' }],
  rightParts: [{ id: 'r1', text: 'Animal' }],
  correctLinks: [{ leftId: 'l1', rightId: 'r1' }],
};
const mockQuestion = {
  id: 'q1',
  questionNumber: 1,
  content: 'Match the animals',
  type: 'MATCHING_1' as const,
  points: 2,
  truncated: false,
  parserConfidence: 1,
  reviewStatus: 'APPROVED' as const,
  matching: mockMatching,
};

jest.mock('../context/AuthContext', () => ({
  useAuth: () => ({ logout: jest.fn(), displayName: 'Teacher' }),
}));

jest.mock('../hooks/useNavDockMode', () => ({
  useNavDockMode: () => ['pinned', jest.fn()],
  TEACHER_NAV_DOCK_STORAGE_KEY: 'teacher-nav-dock',
}));

jest.mock('../services/questionBankService', () => ({
  questionBankService: {
    search: jest.fn(),
    listTags: jest.fn(),
    addQuestion: jest.fn(),
    update: jest.fn(),
  },
}));

jest.mock('@hvantran/ui-component-library', () => ({
  ...jest.requireActual('@hvantran/ui-component-library'),
  ExamIntegrityQuestionBankPreviewModal: ({ isOpen, questions }: { isOpen: boolean; questions: unknown[] }) =>
    isOpen ? JSON.stringify(questions) : null,
  ExamIntegrityAddQuestionDialog: ({ isOpen, onSubmit }: {
    isOpen: boolean;
    onSubmit: (value: object) => void;
  }) => isOpen ? (
    <button onClick={() => onSubmit({
      content: 'Match the animals', type: 'MATCHING_1', points: 2,
      options: [], optionImages: [], correctAnswer: '', tags: '', imageData: '',
      matching: mockMatching,
    })}>Submit matching</button>
  ) : null,
  ExamIntegrityQuestionBankEditCard: ({ initialValues, onSave }: {
    initialValues: { matching?: unknown };
    onSave: (value: object) => void;
  }) => (
    <button onClick={() => onSave(initialValues)}>
      {JSON.stringify(initialValues.matching)}
    </button>
  ),
}));

import { questionBankService } from '../services/questionBankService';

it('passes saved matching parts and links into teacher preview', async () => {
  jest.mocked(questionBankService.search).mockResolvedValue({
    content: [mockQuestion],
    totalElements: 1,
    totalPages: 1,
    number: 0,
    size: 20,
  });
  jest.mocked(questionBankService.listTags).mockResolvedValue([]);

  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter><QuestionBankPage /></MemoryRouter>
    </QueryClientProvider>,
  );
  fireEvent.click(await screen.findByRole('button', { name: /preview/i }));

  await waitFor(() => {
    expect(screen.getByText(/"leftParts"/)).toHaveTextContent('"leftId":"l1"');
    expect(screen.getByText(/"leftParts"/)).toHaveTextContent('data:image/png;base64,aGVsbG8=');
    expect(screen.getByText(/"leftParts"/)).toHaveTextContent('"points":2');
  });
});

it('sends matching data when adding a question', async () => {
  jest.mocked(questionBankService.search).mockResolvedValue({
    content: [], totalElements: 0, totalPages: 0, number: 0, size: 20,
  });
  jest.mocked(questionBankService.listTags).mockResolvedValue([]);
  jest.mocked(questionBankService.addQuestion).mockResolvedValue(mockQuestion);

  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter><QuestionBankPage /></MemoryRouter>
    </QueryClientProvider>,
  );
  fireEvent.click(await screen.findByRole('button', { name: /add question/i }));
  fireEvent.click(screen.getByRole('button', { name: 'Submit matching' }));
  await waitFor(() => expect(questionBankService.addQuestion).toHaveBeenCalledWith(
    expect.objectContaining({ type: 'MATCHING_1', matching: mockMatching }),
  ));
});

it('loads and saves matching data when editing a question', async () => {
  jest.mocked(questionBankService.search).mockResolvedValue({
    content: [mockQuestion],
    totalElements: 1, totalPages: 1, number: 0, size: 20,
  });
  jest.mocked(questionBankService.listTags).mockResolvedValue([]);
  jest.mocked(questionBankService.update).mockResolvedValue(mockQuestion);

  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter><QuestionBankPage /></MemoryRouter>
    </QueryClientProvider>,
  );
  fireEvent.click(await screen.findByRole('button', { name: /edit/i }));
  fireEvent.click(await screen.findByRole('button', { name: /"leftParts"/ }));
  await waitFor(() => expect(questionBankService.update).toHaveBeenCalledWith(
    'q1', expect.objectContaining({ type: 'MATCHING_1', matching: mockMatching }),
  ));
});

it('filters question-bank requests by matching layout', async () => {
  jest.mocked(questionBankService.search).mockResolvedValue({
    content: [], totalElements: 0, totalPages: 0, number: 0, size: 20,
  });
  jest.mocked(questionBankService.listTags).mockResolvedValue([]);
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter><QuestionBankPage /></MemoryRouter>
    </QueryClientProvider>,
  );
  const option = await screen.findByRole('option', { name: 'Matching 4' });
  fireEvent.change(option.parentElement!, { target: { value: 'MATCHING_4' } });
  await waitFor(() => expect(questionBankService.search).toHaveBeenCalledWith(
    expect.objectContaining({ type: 'MATCHING_4' }),
  ));
});
