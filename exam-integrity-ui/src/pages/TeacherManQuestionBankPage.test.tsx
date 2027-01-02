import React from 'react';
import '@testing-library/jest-dom';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ThemeProvider } from '@hvantran/ui-component-library';
import { MemoryRouter } from 'react-router-dom';
import { questionBankService } from '../services/questionBankService';
import QuestionBankPage, {
  extractOptionParts,
  serializeOption,
} from './TeacherManQuestionBankPage';

jest.mock('../context/AuthContext', () => ({
  ...jest.requireActual('../context/AuthContext'),
  useAuth: () => ({ logout: jest.fn(), displayName: 'Teacher' }),
}));

jest.mock('../services/questionBankService', () => ({
  questionBankService: {
    search: jest.fn(),
    listTags: jest.fn(),
    update: jest.fn(),
    addQuestion: jest.fn(),
  },
}));

describe('TeacherManQuestionBankPage', () => {
  it('extractOptionParts handles plain text without image', () => {
    expect(extractOptionParts('Paris')).toEqual({ text: 'Paris' });
    expect(extractOptionParts('A. London')).toEqual({ text: 'London' });
    expect(extractOptionParts('')).toEqual({ text: '' });
  });

  describe('Question bank picture coloring', () => {
    const question = {
      id: 'question-1',
      questionNumber: 1,
      content: 'Color the picture',
      type: 'ESSAY_SHORT',
      points: 2,
      imageData: 'data:image/png;base64,abc',
      coloringEnabled: true,
      parserConfidence: 1,
      truncated: false,
      reviewStatus: 'APPROVED',
    };

    beforeEach(() => {
      jest.clearAllMocks();
      (questionBankService.search as jest.Mock).mockResolvedValue({
        content: [question],
        totalElements: 1,
      });
      (questionBankService.listTags as jest.Mock).mockResolvedValue([]);
      (questionBankService.update as jest.Mock).mockResolvedValue(question);
      (questionBankService.addQuestion as jest.Mock).mockResolvedValue(question);
    });

    const renderPage = () => {
      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      return render(
        <QueryClientProvider client={client}>
          <ThemeProvider>
            <MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }}>
              <QuestionBankPage />
            </MemoryRouter>
          </ThemeProvider>
        </QueryClientProvider>,
      );
    };

    it.each([false, true])('loads coloring=%s and saves the opposite choice', async (enabled) => {
      (questionBankService.search as jest.Mock).mockResolvedValue({
        content: [{ ...question, coloringEnabled: enabled }],
        totalElements: 1,
      });
      renderPage();
      fireEvent.click(await screen.findByRole('button', { name: 'Edit' }));
      const checkbox = screen.getByRole('checkbox', {
        name: 'Enable picture coloring',
      }) as HTMLInputElement;
      expect(checkbox.checked).toBe(enabled);
      fireEvent.click(checkbox);
      fireEvent.click(screen.getByRole('button', { name: 'Save Changes' }));
      await waitFor(() =>
        expect(questionBankService.update).toHaveBeenCalledWith(
          'question-1',
          expect.objectContaining({ imageData: question.imageData, coloringEnabled: !enabled }),
        ),
      );
    });

    it('sends the coloring choice when adding a question', async () => {
      renderPage();
      fireEvent.click(await screen.findByRole('button', { name: 'Add Question' }));
      const dialog = within(screen.getByRole('dialog'));
      fireEvent.change(dialog.getByPlaceholderText('Question Content'), {
        target: { value: 'Draw a flower' },
      });
      fireEvent.change(dialog.getAllByRole('combobox')[0], { target: { value: 'ESSAY_LONG' } });
      fireEvent.change(dialog.getByLabelText('Upload Image'), {
        target: { files: [new File(['image'], 'picture.png', { type: 'image/png' })] },
      });
      fireEvent.click(await dialog.findByRole('checkbox', { name: 'Enable picture coloring' }));
      fireEvent.click(dialog.getByRole('button', { name: 'Add Question' }));
      await waitFor(() =>
        expect(questionBankService.addQuestion).toHaveBeenCalledWith(
          expect.objectContaining({ type: 'ESSAY_LONG', coloringEnabled: true }),
        ),
      );
    });
  });

  it('extractOptionParts separates text and base64 image data', () => {
    const raw = 'Cat data:image/png;base64,sampleBase64Data';
    expect(extractOptionParts(raw)).toEqual({
      text: 'Cat',
      imageBase64: 'data:image/png;base64,sampleBase64Data',
    });
  });

  it('extractOptionParts strips option label prefix with image', () => {
    const raw = 'B. Dog data:image/jpeg;base64,dogImage';
    expect(extractOptionParts(raw)).toEqual({
      text: 'Dog',
      imageBase64: 'data:image/jpeg;base64,dogImage',
    });
  });

  it('extractOptionParts handles image only option', () => {
    const raw = 'data:image/webp;base64,onlyImage';
    expect(extractOptionParts(raw)).toEqual({
      text: '',
      imageBase64: 'data:image/webp;base64,onlyImage',
    });
  });

  it('serializeOption formats option text and image correctly', () => {
    expect(serializeOption('Apple')).toBe('Apple');
    expect(serializeOption('Apple', 'data:image/png;base64,appleImg')).toBe(
      'Apple data:image/png;base64,appleImg',
    );
    expect(serializeOption('', 'data:image/png;base64,appleImg')).toBe(
      'data:image/png;base64,appleImg',
    );
    expect(serializeOption('')).toBe('');
  });
});
