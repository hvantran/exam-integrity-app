import React from 'react';
import '@testing-library/jest-dom';
import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ExamIntegrityMatchingPreview } from '@hvantran/ui-component-library';

const matching = {
  leftParts: [{ id: 'l1', text: 'Cat' }, { id: 'l2', text: 'Dog' }],
  rightParts: [{ id: 'r1', text: 'Animal' }, { id: 'r2', text: 'Plant' }],
  correctLinks: [{ leftId: 'l1', rightId: 'r1' }, { leftId: 'l2', rightId: 'r1' }],
};

it('shows connection progress and per-prompt feedback', () => {
  render(<ExamIntegrityMatchingPreview matching={matching} layout="MATCHING_1" points={4} />);
  expect(screen.getByText('0 of 2 matched')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: /Left part 1: Cat/ }));
  expect(screen.getByText(/Now select a match for Cat/)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: /Right part 2: Plant/ }));
  expect(screen.getByText('1 of 2 matched')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Check matches' }));
  expect(screen.getByText(/Incorrect.*Animal/)).toBeInTheDocument();
  expect(screen.getByText(/Not answered.*Animal/)).toBeInTheDocument();
});

it('allows shared targets, replacement, removal, and proportional scoring', () => {
  render(<ExamIntegrityMatchingPreview matching={matching} layout="MATCHING_1" points={4} />);
  const cat = screen.getByRole('button', { name: /Left part 1: Cat/ });
  const dog = screen.getByRole('button', { name: /Left part 2: Dog/ });
  const animal = screen.getByRole('button', { name: /Right part 1: Animal/ });
  const plant = screen.getByRole('button', { name: /Right part 2: Plant/ });
  fireEvent.click(cat);
  fireEvent.click(animal);
  fireEvent.click(dog);
  fireEvent.click(animal);
  expect(within(screen.getByLabelText('Current connections')).getAllByText(/Animal/)).toHaveLength(2);
  fireEvent.click(screen.getByRole('button', { name: 'Check matches' }));
  expect(screen.getByRole('status')).toHaveTextContent('Score: 4 / 4');
  fireEvent.click(cat);
  fireEvent.click(plant);
  fireEvent.click(screen.getByRole('button', { name: 'Check matches' }));
  expect(screen.getByRole('status')).toHaveTextContent('Score: 2 / 4');
  fireEvent.click(screen.getByRole('button', { name: 'Remove connection for Dog' }));
  fireEvent.click(screen.getByRole('button', { name: 'Check matches' }));
  expect(screen.getByRole('status')).toHaveTextContent('Score: 0 / 4');
});

it('updates connection coordinates when the layout changes', () => {
  const rect = (left: number, top: number, width: number, height: number) =>
    ({ left, top, width, height, right: left + width, bottom: top + height, x: left, y: top, toJSON: () => ({}) });
  const { container } = render(<ExamIntegrityMatchingPreview matching={matching} layout="MATCHING_1" points={4} />);
  const layout = container.querySelector('[data-matching-layout]') as HTMLElement;
  const cat = screen.getByRole('button', { name: /Left part 1: Cat/ });
  const animal = screen.getByRole('button', { name: /Right part 1: Animal/ });
  layout.getBoundingClientRect = () => rect(10, 20, 300, 200);
  cat.getBoundingClientRect = () => rect(20, 30, 40, 20);
  animal.getBoundingClientRect = () => rect(200, 80, 40, 20);
  fireEvent.click(cat);
  fireEvent.click(animal);
  const line = container.querySelector('[data-matching-layout] > svg > line');
  expect(line).toHaveAttribute('x1', '30');
  expect(line).toHaveAttribute('x2', '210');
  animal.getBoundingClientRect = () => rect(250, 80, 40, 20);
  fireEvent(window, new Event('resize'));
  expect(line).toHaveAttribute('x2', '260');
});

it('connects parts using the keyboard', async () => {
  const user = userEvent.setup();
  render(<ExamIntegrityMatchingPreview matching={matching} layout="MATCHING_3" points={4} />);
  await user.tab();
  expect(screen.getByRole('button', { name: /Left part 1: Cat/ })).toHaveFocus();
  await user.keyboard('{Enter}');
  await user.tab();
  await user.tab();
  await user.keyboard(' ');
  expect(screen.getByLabelText('Current connections')).toHaveTextContent('Cat — Animal');
});
