package com.hoatv.exam.integrity.config;

import com.hoatv.exam.integrity.controllers.ExamController;
import com.hoatv.exam.integrity.security.UserContextFilter;
import com.hoatv.exam.integrity.services.ExamService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ExamController.class)
@ContextConfiguration(classes = {ExamController.class, SecurityConfig.class, UserContextFilter.class})
class ExamExportSecurityTest {
    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ExamService examService;

    @MockBean
    private JwtDecoder jwtDecoder;

    @Test
    void studentCannotExportExamAnswerKeys() throws Exception {
        mockMvc.perform(get("/api/exams/exam-1/export").with(user("student").roles("STUDENT")))
            .andExpect(status().isForbidden());
    }

    @Test
    void teacherCanExportExam() throws Exception {
        mockMvc.perform(get("/api/exams/exam-1/export").with(user("teacher").roles("TEACHER")))
            .andExpect(status().isOk());
    }
}
