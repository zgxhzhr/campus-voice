package com.campusvoice;

import com.campusvoice.entity.EmailCode;
import com.campusvoice.mapper.EmailCodeMapper;
import com.campusvoice.mapper.RiskActionLogMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** P0-3：非 dev 环境 SMTP 失败时不回显验证码，返回明确 503 且响应体无 devCode */
@SpringBootTest
@AutoConfigureMockMvc
class MailContractTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private JavaMailSender mailSender;
    @MockitoBean private EmailCodeMapper emailCodeMapper;
    @MockitoBean private RiskActionLogMapper riskActionLogMapper;

    @Test
    void smtpFailureDoesNotLeakDevCodeAndReturns503() throws Exception {
        when(emailCodeMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            EmailCode row = inv.getArgument(0);
            row.setId(1L);
            return 1;
        }).when(emailCodeMapper).insert(any(EmailCode.class));
        doThrow(new MailSendException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));

        mockMvc.perform(post("/api/v1/student/auth/send-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"student@example.edu.cn\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503))
                .andExpect(jsonPath("$.data").doesNotExist());
    }
}
