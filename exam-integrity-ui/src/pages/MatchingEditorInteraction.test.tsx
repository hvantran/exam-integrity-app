import React, { useState } from 'react';
import '@testing-library/jest-dom';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { ExamIntegrityMatchingEditor } from '@hvantran/ui-component-library';
import type { MatchingQuestion } from '../types/exam.types';

it('guides teachers through incomplete matching questions', () => {
  const Editor = () => {
    const [value, setValue] = useState<MatchingQuestion>({
      leftParts: [{ id: 'l1', text: 'Cat' }, { id: 'l2', text: 'Dog' }],
      rightParts: [{ id: 'r1', text: 'Animal' }],
      correctLinks: [{ leftId: 'l1', rightId: 'r1' }],
    });
    return <ExamIntegrityMatchingEditor value={value} onChange={setValue} />;
  };
  render(<Editor />);
  expect(screen.getByText('1 of 2 prompts matched')).toBeInTheDocument();
  fireEvent.change(screen.getByLabelText('Correct choice for prompt 2'), { target: { value: 'r1' } });
  expect(screen.getByText('2 of 2 prompts matched')).toBeInTheDocument();
});

it('clears affected correct links when a right part is removed', () => {
  const onChange = jest.fn();
  render(
    <ExamIntegrityMatchingEditor
      value={{
        leftParts: [{ id: 'l1', text: 'Cat' }, { id: 'l2', text: 'Dog' }],
        rightParts: [{ id: 'r1', text: 'Animal' }],
        correctLinks: [{ leftId: 'l1', rightId: 'r1' }, { leftId: 'l2', rightId: 'r1' }],
      }}
      onChange={onChange}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: 'Remove right part 1' }));
  expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ rightParts: [], correctLinks: [] }));
});

it('keeps the most recently chosen image when uploads finish out of order', () => {
  const readers: FileReader[] = [];
  const read = jest.spyOn(FileReader.prototype, 'readAsDataURL').mockImplementation(function (this: FileReader) {
    readers.push(this);
  });

  const Editor = () => {
    const [value, setValue] = useState<MatchingQuestion>({
      leftParts: [{ id: 'l1', text: 'Cat' }], rightParts: [], correctLinks: [],
    });
    return <ExamIntegrityMatchingEditor value={value} onChange={setValue} />;
  };
  try {
    render(<Editor />);
    const input = screen.getByLabelText('Left part 1 image');
    fireEvent.change(input, { target: { files: [new File(['old'], 'old.png', { type: 'image/png' })] } });
    fireEvent.change(input, { target: { files: [new File(['new'], 'new.png', { type: 'image/png' })] } });
    act(() => {
      Object.defineProperty(readers[1], 'result', { value: 'data:image/png;base64,bmV3' });
      readers[1].dispatchEvent(new ProgressEvent('load'));
      Object.defineProperty(readers[0], 'result', { value: 'data:image/png;base64,b2xk' });
      readers[0].dispatchEvent(new ProgressEvent('load'));
    });
    expect(screen.getByAltText('Left part 1')).toHaveAttribute('src', 'data:image/png;base64,bmV3');
  } finally {
    read.mockRestore();
  }
});

it('retains images when uploads for different parts finish together', () => {
  const readers: FileReader[] = [];
  const read = jest.spyOn(FileReader.prototype, 'readAsDataURL').mockImplementation(function (this: FileReader) {
    readers.push(this);
  });
  const Editor = () => {
    const [value, setValue] = useState<MatchingQuestion>({
      leftParts: [{ id: 'l1', text: 'Cat' }, { id: 'l2', text: 'Dog' }],
      rightParts: [], correctLinks: [],
    });
    return <ExamIntegrityMatchingEditor value={value} onChange={setValue} />;
  };
  try {
    render(<Editor />);
    fireEvent.change(screen.getByLabelText('Left part 1 image'), {
      target: { files: [new File(['cat'], 'cat.png', { type: 'image/png' })] },
    });
    fireEvent.change(screen.getByLabelText('Left part 2 image'), {
      target: { files: [new File(['dog'], 'dog.png', { type: 'image/png' })] },
    });
    act(() => {
      Object.defineProperty(readers[0], 'result', { value: 'data:image/png;base64,Y2F0' });
      readers[0].dispatchEvent(new ProgressEvent('load'));
      Object.defineProperty(readers[1], 'result', { value: 'data:image/png;base64,ZG9n' });
      readers[1].dispatchEvent(new ProgressEvent('load'));
    });
    expect(screen.getByAltText('Left part 1')).toHaveAttribute('src', 'data:image/png;base64,Y2F0');
    expect(screen.getByAltText('Left part 2')).toHaveAttribute('src', 'data:image/png;base64,ZG9n');
  } finally {
    read.mockRestore();
  }
});
