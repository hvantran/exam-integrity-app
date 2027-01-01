import React from 'react';
import '@testing-library/jest-dom';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ThemeProvider } from '@hvantran/ui-component-library';
import { MemoryRouter } from 'react-router-dom';
import { toast } from 'react-toastify';
import { examService } from '../services/examService';
import TeacherManDashboardPage from './TeacherManDashboardPage';

jest.mock('../context/AuthContext', () => ({
  ...jest.requireActual('../context/AuthContext'),
  useAuth: () => ({ logout: jest.fn(), displayName: 'Teacher' }),
}));

jest.mock('../services/examService', () => ({
  examService: {
    listAllExams: jest.fn(),
    setPublication: jest.fn(),
  },
}));

const exams = [
  {
    id: 'draft-1',
    title: 'Draft exam',
    status: 'DRAFT',
    durationSeconds: 1800,
    questionCount: 1,
    totalPoints: 1,
  },
  {
    id: 'active-1',
    title: 'Published exam',
    status: 'ACTIVE',
    durationSeconds: 1800,
    questionCount: 1,
    totalPoints: 1,
  },
];

beforeEach(() => {
  jest.clearAllMocks();
  (examService.listAllExams as jest.Mock).mockResolvedValue(exams);
});

function renderDashboard() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <ThemeProvider>
        <MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }}>
          <TeacherManDashboardPage />
        </MemoryRouter>
      </ThemeProvider>
    </QueryClientProvider>,
  );
}

async function findExamCard(title: string) {
  const heading = await screen.findByRole('heading', { name: title });
  return heading.closest<HTMLElement>('.group')!;
}

it('publishes a draft and unpublishes a published exam from their cards', async () => {
  let currentExams = exams.map((exam) => ({ ...exam }));
  (examService.listAllExams as jest.Mock).mockImplementation(async () => currentExams);
  (examService.setPublication as jest.Mock).mockImplementation(async (examId, published) => {
    currentExams = currentExams.map((exam) =>
      exam.id === examId ? { ...exam, status: published ? 'ACTIVE' : 'DRAFT' } : exam,
    );
    return currentExams.find((exam) => exam.id === examId);
  });
  renderDashboard();

  const draft = await findExamCard('Draft exam');
  const publishButton = within(draft).getByRole('button', { name: 'Publish' });
  expect(publishButton.parentElement).toContainElement(
    within(draft).getByRole('button', { name: 'Delete' }),
  );
  fireEvent.click(publishButton);
  await within(draft).findByRole('button', { name: 'Unpublish' });

  const published = await findExamCard('Published exam');
  fireEvent.click(within(published).getByRole('button', { name: 'Unpublish' }));
  await within(published).findByRole('button', { name: 'Publish' });
});

it('keeps the previous status and reports a failed publication', async () => {
  const showError = jest.spyOn(toast, 'error').mockImplementation(() => 'toast-id');
  (examService.setPublication as jest.Mock).mockRejectedValue(new Error('Server unavailable'));
  renderDashboard();

  const draft = await findExamCard('Draft exam');
  fireEvent.click(within(draft).getByRole('button', { name: 'Publish' }));

  await waitFor(() => expect(showError).toHaveBeenCalledWith('Server unavailable'));
  expect(within(draft).getByRole('button', { name: 'Publish' })).toBeEnabled();
  showError.mockRestore();
});
