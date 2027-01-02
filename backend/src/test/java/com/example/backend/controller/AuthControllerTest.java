package com.example.backend.controller;

import com.example.backend.common.exception.CustomException;
import com.example.backend.common.exception.ErrorCode;
import com.example.backend.dto.RegisterRequest;
import com.example.backend.dto.TokenResponseDto;
import com.example.backend.service.AuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Map;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AuthController.class)
class AuthControllerTest {

    private static final String VALID_EMAIL = "test@test.com";
    private static final String VALID_PASSWORD = "password123";
    private static final String VALID_NICKNAME = "테스터";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private AuthService authService;

    // ---------- 공통 헬퍼 ----------

    private ResultActions postRegister(String email, String password, String nickname) throws Exception {
        RegisterRequest request = RegisterRequest.builder()
                .email(email)
                .password(password)
                .nickname(nickname)
                .regionId(1L)
                .build();

        return mockMvc.perform(post("/api/auth/register")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }

    private ResultActions postLogin() throws Exception {
        return postLogin(null);
    }

    private ResultActions postLogin(String realIp) throws Exception {
        Map<String, String> loginRequest = Map.of("email", VALID_EMAIL, "password", VALID_PASSWORD);

        MockHttpServletRequestBuilder builder = post("/api/auth/login")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(loginRequest));
        if (realIp != null) {
            builder.header("X-Real-IP", realIp);
        }
        return mockMvc.perform(builder);
    }

    private ResultActions postReissue() throws Exception {
        return mockMvc.perform(post("/api/auth/reissue")
                .with(csrf())
                .cookie(new Cookie("refreshToken", "old-refresh-token")));
    }

    private TokenResponseDto tokens(String accessToken, String refreshToken) {
        return TokenResponseDto.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .refreshTokenExpirationTime(3600000L)
                .build();
    }

    // ---------- 회원가입 ----------

    @Nested
    @WithMockUser
    @DisplayName("회원가입 - 기본, 닉네임 검증")
    class Register {

        @Test
        @DisplayName("회원가입 API 테스트 - 201 Created 반환")
        void register_test() throws Exception {
            postRegister(VALID_EMAIL, VALID_PASSWORD, VALID_NICKNAME)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.message").value("회원가입이 완료되었습니다!"));
        }

        @ParameterizedTest(name = "[{index}] 닉네임 = \"{0}\"")
        @ValueSource(strings = {"a", "가 나", " 홍길동", "abcdefghijk", "닉네임!", "a b"})
        @DisplayName("닉네임이 형식(공백 없이 한글·영문·숫자 2~10자)에 맞지 않으면 400을 반환한다")
        void register_api_fail_invalidNicknameFormat(String nickname) throws Exception {
            postRegister(VALID_EMAIL, VALID_PASSWORD, nickname)
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(authService);   // 검증에서 걸러져 서비스까지 가지 않아야 함
        }
    }

    @Nested
    @WithMockUser
    @DisplayName("회원가입 - 이메일 검증")
    class RegisterEmailValidation {

        static Stream<String> invalidEmails() {
            return Stream.of(
                    "",
                    "abc",
                    "a@",
                    "a@b",
                    "a b@c.com",
                    " user@test.com",
                    "a@b@c.com",
                    "a".repeat(92) + "@test.com"   // 101자
            );
        }

        static Stream<String> validEmails() {
            return Stream.of(
                    "user@test.com",
                    "a@b.co",
                    "first.last+tag@sub.example.com"
            );
        }

        @ParameterizedTest(name = "[{index}] 이메일 = \"{0}\"")
        @MethodSource("invalidEmails")
        @DisplayName("이메일 형식이 올바르지 않거나 100자를 넘으면 400을 반환하고 서비스를 호출하지 않는다")
        void register_api_fail_invalidEmailFormat(String email) throws Exception {
            postRegister(email, VALID_PASSWORD, VALID_NICKNAME)
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(authService);
        }

        @ParameterizedTest(name = "[{index}] 이메일 = \"{0}\"")
        @MethodSource("validEmails")
        @DisplayName("올바른 형식의 이메일이면 가입 요청이 정상 처리된다")
        void register_api_success_validEmailFormat(String email) throws Exception {
            postRegister(email, VALID_PASSWORD, VALID_NICKNAME)
                    .andExpect(status().isCreated());

            verify(authService).register(any(RegisterRequest.class));
        }
    }

    @Nested
    @WithMockUser
    @DisplayName("회원가입 - 비밀번호 검증")
    class RegisterPasswordValidation {

        static Stream<String> invalidPasswords() {
            return Stream.of(
                    "",
                    "1234567",        // 7자
                    "        ",       // 공백 8자
                    "a".repeat(65)    // 65자
            );
        }

        static Stream<String> validPasswords() {
            return Stream.of(
                    "password",       // 8자
                    "a".repeat(64)    // 64자
            );
        }

        @ParameterizedTest(name = "[{index}] 비밀번호 길이 = {0}")
        @MethodSource("invalidPasswords")
        @DisplayName("비밀번호가 8자 미만이거나 64자를 넘거나 공백뿐이면 400을 반환하고 서비스를 호출하지 않는다")
        void register_api_fail_invalidPassword(String password) throws Exception {
            postRegister(VALID_EMAIL, password, VALID_NICKNAME)
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(authService);
        }

        @ParameterizedTest(name = "[{index}] 비밀번호 길이 = {0}")
        @MethodSource("validPasswords")
        @DisplayName("비밀번호가 8자 이상 64자 이하이면 가입 요청이 정상 처리된다")
        void register_api_success_validPassword(String password) throws Exception {
            postRegister(VALID_EMAIL, password, VALID_NICKNAME)
                    .andExpect(status().isCreated());

            verify(authService).register(any(RegisterRequest.class));
        }
    }

    // ---------- 로그인 ----------

    @Nested
    @WithMockUser
    @DisplayName("로그인")
    class Login {

        @Test
        @DisplayName("로그인 API 테스트 - 쿠키 설정 및 토큰 반환")
        void login_test() throws Exception {
            given(authService.login(any(), any(), any())).willReturn(tokens("access-token", "refresh-token"));

            postLogin()
                    .andExpect(status().isOk())
                    .andExpect(header().exists("Set-Cookie"))
                    .andExpect(header().string("Set-Cookie", containsString("SameSite=Strict")))
                    .andExpect(header().string("Set-Cookie", not(containsString("SameSite=None"))))
                    .andExpect(jsonPath("$.accessToken").value("access-token"));
        }

        @Test
        @DisplayName("로그인 성공 시 refreshToken은 body에 없고 HttpOnly, Secure 쿠키로만 전달된다")
        void login_api_success_refreshTokenOnlyInCookie() throws Exception {
            given(authService.login(any(), any(), any())).willReturn(tokens("access-token", "RT-VALUE"));

            postLogin()
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.refreshToken").doesNotExist())
                    .andExpect(content().string(not(containsString("RT-VALUE"))))
                    .andExpect(header().string("Set-Cookie", containsString("refreshToken=RT-VALUE")))
                    .andExpect(header().string("Set-Cookie", containsString("HttpOnly")))
                    .andExpect(header().string("Set-Cookie", containsString("Secure")));
        }

        @Test
        @DisplayName("X-Real-IP 헤더 값을 클라이언트 IP로 서비스에 전달한다")
        void login_passesRealIp() throws Exception {
            given(authService.login(any(), any(), any())).willReturn(tokens("at", "rt"));

            postLogin("3.3.3.3").andExpect(status().isOk());

            verify(authService).login(VALID_EMAIL, VALID_PASSWORD, "3.3.3.3");
        }

        @Test
        @DisplayName("X-Real-IP 헤더가 없으면 요청의 원격 주소를 IP로 쓴다")
        void login_noRealIpHeader_usesRemoteAddr() throws Exception {
            given(authService.login(any(), any(), any())).willReturn(tokens("at", "rt"));

            postLogin().andExpect(status().isOk());

            verify(authService).login(VALID_EMAIL, VALID_PASSWORD, "127.0.0.1");
        }

        @Test
        @DisplayName("로그인 시도가 차단되면 429를 반환한다")
        void login_blocked_returns429() throws Exception {
            given(authService.login(any(), any(), any()))
                    .willThrow(new CustomException(ErrorCode.TOO_MANY_LOGIN_ATTEMPTS));

            postLogin().andExpect(status().isTooManyRequests());
        }

        static Stream<String> invalidLoginBodies() {
            return Stream.of(
                    "{\"password\":\"password123\"}",                       // 이메일 없음
                    "{\"email\":\"\",\"password\":\"password123\"}",        // 이메일 빈 값
                    "{\"email\":\"test@test.com\"}",                        // 비밀번호 없음
                    "{\"email\":\"test@test.com\",\"password\":\"\"}",      // 비밀번호 빈 값
                    "{\"email\":\"  \",\"password\":\"  \"}"                // 공백뿐
            );
        }

        @ParameterizedTest(name = "[{index}] 본문 = {0}")
        @MethodSource("invalidLoginBodies")
        @DisplayName("이메일이나 비밀번호가 없거나 비어 있으면 400을 반환하고 서비스를 호출하지 않는다")
        void login_api_fail_blankFields(String body) throws Exception {
            mockMvc.perform(post("/api/auth/login")
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(authService);
        }


    }

    // ---------- 토큰 재발급 ----------

    @Nested
    @WithMockUser
    @DisplayName("토큰 재발급")
    class Reissue {

        @Test
        @DisplayName("토큰 재발급 API 테스트 - 쿠키가 SameSite=Strict 하나로만 설정된다")
        void reissue_test() throws Exception {
            given(authService.reissue(any())).willReturn(tokens("new-access-token", "new-refresh-token"));

            postReissue()
                    .andExpect(status().isOk())
                    .andExpect(header().exists("Set-Cookie"))
                    .andExpect(header().string("Set-Cookie", containsString("SameSite=Strict")))
                    .andExpect(header().string("Set-Cookie", not(containsString("SameSite=None"))))
                    .andExpect(jsonPath("$.accessToken").value("new-access-token"));
        }

        @Test
        @DisplayName("재발급 성공 시 refreshToken은 body에 없고 HttpOnly, Secure 쿠키로만 전달된다")
        void reissue_api_success_refreshTokenOnlyInCookie() throws Exception {
            given(authService.reissue(any())).willReturn(tokens("new-access-token", "NEW-RT-VALUE"));

            postReissue()
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.refreshToken").doesNotExist())
                    .andExpect(content().string(not(containsString("NEW-RT-VALUE"))))
                    .andExpect(header().string("Set-Cookie", containsString("refreshToken=NEW-RT-VALUE")))
                    .andExpect(header().string("Set-Cookie", containsString("HttpOnly")))
                    .andExpect(header().string("Set-Cookie", containsString("Secure")));
        }
    }

    // ---------- 로그아웃 ----------

    @Nested
    @WithMockUser
    @DisplayName("로그아웃")
    class Logout {

        @Test
        @DisplayName("로그아웃 API 테스트 - 쿠키 만료")
        void logout_test() throws Exception {
            mockMvc.perform(post("/api/auth/logout")
                            .with(csrf())
                            .header("Authorization", "Bearer some-access-token"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));
        }
    }
}