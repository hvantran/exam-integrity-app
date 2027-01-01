package com.hoatv.exam.integrity.controllers;

import com.hoatv.exam.integrity.config.SecurityConfig;
import com.hoatv.exam.integrity.security.UserContextFilter;
import com.hoatv.exam.integrity.services.ExamService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ExamController.class)
@ContextConfiguration(classes = {ExamController.class, SecurityConfig.class, UserContextFilter.class})
class ExamPublicationSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ExamService examService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void studentCannotChangePublicationOrListAllExams() throws Exception {
        mockMvc.perform(put("/api/exams/exam-1/publication")
                .with(user("student").roles("STUDENT"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"published\":true}"))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/exams/all").with(user("student").roles("STUDENT")))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/exams/exam-1/export").with(user("student").roles("STUDENT")))
            .andExpect(status().isForbidden());
    }

    @Test
    void teacherCanChangePublication() throws Exception {
        mockMvc.perform(put("/api/exams/exam-1/publication")
                .with(user("teacher").roles("TEACHER"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"published\":true}"))
            .andExpect(status().isOk());
    }

    @Test
    void publicationRequiresAnExplicitBoolean() throws Exception {
        mockMvc.perform(put("/api/exams/exam-1/publication")
                .with(user("teacher").roles("TEACHER"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isBadRequest());
    }
}
