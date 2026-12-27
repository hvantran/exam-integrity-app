import React from 'react';
import '@testing-library/jest-dom';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { ExamIntegrityQuestionPickerModal } from '@hvantran/ui-component-library';

it('verifies selected off-page questions before allowing exam updates', async () => {
  const search = jest.fn().mockResolvedValue({ content: [], totalElements: 0, totalPages: 1 });
  const fetchSelected = jest.fn().mockResolvedValue([{
    id: 'matching-1', questionNumber: 1, content: 'Match', type: 'MATCHING_1', points: 2,
  }]);
  const submit = jest.fn();
  render(
    <ExamIntegrityQuestionPickerModal
      isOpen
      mode="edit"
      initialSelectedQuestionIds={['matching-1']}
      onClose={() => {}}
      onSubmitSelection={submit}
      onSearchQuestions={search}
      onFetchByIds={fetchSelected}
    />,
  );
  await waitFor(() => expect(fetchSelected).toHaveBeenCalledWith(['matching-1']));
  fireEvent.click(screen.getByTitle('Show selected questions only'));
  await screen.findByText('Match');
  const update = screen.getByRole('button', { name: /Update Questions/ });
  expect(update).toBeDisabled();
  fireEvent.click(update);
  expect(submit).not.toHaveBeenCalled();
});

it('allows verified supported selections', async () => {
  const fetchSelected = jest.fn().mockResolvedValue([{
    id: 'mcq-1', questionNumber: 1, content: 'Question', type: 'MCQ', points: 1,
  }]);
  const submit = jest.fn();
  render(
    <ExamIntegrityQuestionPickerModal
      isOpen mode="edit" initialSelectedQuestionIds={['mcq-1']}
      onClose={() => {}} onSubmitSelection={submit}
      onSearchQuestions={async () => ({ content: [], totalElements: 0, totalPages: 1 })}
      onFetchByIds={fetchSelected}
    />,
  );
  const update = screen.getByRole('button', { name: /Update Questions/ });
  await waitFor(() => expect(update).toBeEnabled());
  fireEvent.click(update);
  expect(submit).toHaveBeenCalledWith(['mcq-1']);
});

it('blocks submission and reports failed selection verification', async () => {
  const fetchSelected = jest.fn().mockRejectedValue(new Error('Network error'));
  render(
    <ExamIntegrityQuestionPickerModal
      isOpen mode="edit" initialSelectedQuestionIds={['q1']}
      onClose={() => {}} onSubmitSelection={() => {}}
      onSearchQuestions={async () => ({ content: [], totalElements: 0, totalPages: 1 })}
      onFetchByIds={fetchSelected}
    />,
  );
  expect(await screen.findByRole('alert')).toHaveTextContent('Could not verify selected questions');
  expect(screen.getByRole('button', { name: /Update Questions/ })).toBeDisabled();
});
