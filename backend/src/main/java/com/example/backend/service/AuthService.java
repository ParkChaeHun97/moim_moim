package com.example.backend.service;

import com.example.backend.common.exception.CustomException;
import com.example.backend.common.exception.ErrorCode;
import com.example.backend.common.security.JwtTokenProvider;
import com.example.backend.dto.RegisterRequest;
import com.example.backend.dto.TokenResponseDto;
import com.example.backend.entity.Member;
import com.example.backend.entity.Region;
import com.example.backend.repository.MemberRepository;
import com.example.backend.repository.RegionRepository;
import com.example.backend.repository.TokenRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


@Service
@Transactional(readOnly = true)
@Slf4j
@RequiredArgsConstructor
public class AuthService {

    private final MemberRepository memberRepository;
    private final RegionRepository regionRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final PasswordEncoder passwordEncoder;
    private final TokenRepository tokenRepository;
    private final LoginAttemptService loginAttemptService;

    private String dummyPasswordHash;

    @PostConstruct
    void initDummyPasswordHash() {
        // 실제 회원 해시와 같은 인코더·같은 비용으로 만들어야 응답 시간이 맞는다
        this.dummyPasswordHash = passwordEncoder.encode("dummy-password-for-timing");
    }

    private Member authenticate(String email, String password) {
        Member member = memberRepository.findByEmail(email).orElse(null);
        if (member == null) {
            passwordEncoder.matches(password, dummyPasswordHash);   // 시간 맞추기용, 결과는 무시
            throw new CustomException(ErrorCode.INVALID_CREDENTIALS);
        }
        member.validatePassword(passwordEncoder, password);
        return member;
    }


    @Transactional
    public TokenResponseDto login(String email, String password, String ip) {

        loginAttemptService.checkNotBlocked(email, ip);
        Member member;

        try {
            member = authenticate(email, password);
        } catch (CustomException e) {
            if (e.getErrorCode() == ErrorCode.INVALID_CREDENTIALS) {
                loginAttemptService.recordFailure(email, ip);
            }
            throw e;
        }

        loginAttemptService.reset(email, ip);

        TokenResponseDto tokenDto = jwtTokenProvider.createTokenSet(
                member.getId(), email, member.getRole().name());

        tokenRepository.saveRefreshToken(email, tokenDto);

        return tokenDto;
    }

    @Transactional
    public void register(RegisterRequest request) {

        if (memberRepository.existsByEmail(request.getEmail())) {
            throw new CustomException(ErrorCode.DUPLICATE_EMAIL);
        }

         if (memberRepository.existsByNicknameIgnoreCase(request.getNickname())) {
            throw new CustomException(ErrorCode.DUPLICATE_NICKNAME);
        }

        Region region = regionRepository.findById(request.getRegionId())
                .orElseThrow(() -> new CustomException(ErrorCode.REGION_NOT_FOUND));
        Member member = Member.createNewMember(request, passwordEncoder.encode(request.getPassword()), region);

        try {
            memberRepository.saveAndFlush(member);
        } catch (DataIntegrityViolationException e) {
            String msg = String.valueOf(e.getMostSpecificCause().getMessage()).toLowerCase();
            if (msg.contains("uk_member_nickname")) {
                throw new CustomException(ErrorCode.DUPLICATE_NICKNAME);
            }
            if (msg.contains("email")) {
                throw new CustomException(ErrorCode.DUPLICATE_EMAIL);
            }
            throw e;   // 이메일 등 다른 제약 위반은 그대로 던짐
        }

        log.info("회원가입 완료 - Email: {}", request.getEmail());
    }

    @Transactional
    public TokenResponseDto reissue(String refreshToken) {

        // 1. Refresh Token 검증
        jwtTokenProvider.validateTokenOrThrow(refreshToken);

        // 2. 이메일 추출 및 Redis 저장값 확인
        String email = jwtTokenProvider.getUserEmail(refreshToken);

        tokenRepository.validateRefreshToken(email, refreshToken);

        Member member = memberRepository.findByEmail(email)
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));

        // 5. 새로운 토큰 세트 생성 (ID 포함)
        TokenResponseDto newTokenSet = jwtTokenProvider.createTokenSet(
                member.getId(), member.getEmail(), member.getRole().name()
        );

        // 6. Redis 리프레시 토큰 갱신
        tokenRepository.saveRefreshToken(email, newTokenSet);

        return newTokenSet;
    }

    @Transactional
    public void logout(String accessToken) {

        String email = jwtTokenProvider.getUserEmail(accessToken);
        Long expiration = jwtTokenProvider.getExpiration(accessToken);

        // Redis 처리
        tokenRepository.deleteRefreshToken(email);
        tokenRepository.addToBlacklist(accessToken, expiration);
    }
}