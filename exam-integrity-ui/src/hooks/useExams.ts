/** FE-08 */
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { examService } from '../services/examService';
import type { CreateExamFromBankCommand } from '../types/exam.types';

export function useExamList(tags?: string[]) {
  return useQuery({
    queryKey: ['exams', tags],
    queryFn: () => examService.listExams(tags),
  });
}

export function useExam(examId: string) {
  return useQuery({
    queryKey: ['exam', examId],
    queryFn: () => examService.getExam(examId),
    enabled: !!examId,
  });
}

export function useCreateExamFromBank() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (cmd: CreateExamFromBankCommand) => examService.createFromBank(cmd),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['exams'] });
      qc.invalidateQueries({ queryKey: ['teacher-exams'] });
    },
  });
}

export function useUpdateExamQuestionsFromBank() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({
      examId,
      selectedQuestionIds,
    }: {
      examId: string;
      selectedQuestionIds: string[];
    }) => examService.updateQuestionsFromBank(examId, { selectedQuestionIds }),
    onSuccess: (_result, variables) => {
      qc.invalidateQueries({ queryKey: ['exams'] });
      qc.invalidateQueries({ queryKey: ['teacher-exams'] });
      qc.invalidateQueries({ queryKey: ['exam', variables.examId] });
    },
  });
}

export function useSyncExamQuestions() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (examId: string) => examService.syncQuestionsFromBank(examId),
    onSuccess: (_result, examId) => {
      qc.invalidateQueries({ queryKey: ['exams'] });
      qc.invalidateQueries({ queryKey: ['teacher-exams'] });
      qc.invalidateQueries({ queryKey: ['exam', examId] });
    },
  });
}

export function useDeleteExam() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (examId: string) => examService.deleteExam(examId),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['exams'] });
      qc.invalidateQueries({ queryKey: ['teacher-exams'] });
    },
  });
}

export function useSetExamPublication() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ examId, published }: { examId: string; published: boolean }) =>
      examService.setPublication(examId, published),
    onSuccess: (_result, { examId }) => {
      qc.invalidateQueries({ queryKey: ['exams'] });
      qc.invalidateQueries({ queryKey: ['teacher-exams'] });
      qc.invalidateQueries({ queryKey: ['exam', examId] });
    },
  });
}

export function useTagList() {
  return useQuery({
    queryKey: ['exam-tags'],
    queryFn: () => examService.listTags(),
  });
}
