package com.example.backend.service;

import com.example.backend.common.exception.CustomException;
import com.example.backend.common.exception.ErrorCode;
import com.example.backend.dto.ParticipationRequestDto;
import com.example.backend.dto.ParticipationResponse;
import com.example.backend.entity.MeetingPost;
import com.example.backend.entity.Member;
import com.example.backend.entity.Participation;
import com.example.backend.enums.ParticipationRole;
import com.example.backend.enums.ParticipationStatus;
import com.example.backend.enums.Role;
import com.example.backend.repository.MeetingPostRepository;
import com.example.backend.repository.MemberRepository;
import com.example.backend.repository.ParticipationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ParticipationServiceTest {
    @InjectMocks
    private ParticipationService participationService;

    @Mock private NotificationService notificationService;
    @Mock private ParticipationRepository participationRepository;
    @Mock private MeetingPostRepository meetingPostRepository;
    @Mock private MemberRepository memberRepository;

    private Member organizer;
    private Member applicant;
    private MeetingPost meetingPost;
    private ParticipationRequestDto requestDto;

    @BeforeEach
    void setUp() {
        organizer = Member.builder().id(999L).nickname("방장").build();
        applicant = Member.builder().id(1L).nickname("신청자").build();

        meetingPost = MeetingPost.builder()
                .title("백엔드 스터디")
                .capacity(5)
                .creator(organizer)
                .build();
        ReflectionTestUtils.setField(meetingPost, "id", 100L);

        requestDto = new ParticipationRequestDto(100L, "열심히 참여하겠습니다!");
    }

    @Nested
    @DisplayName("참여 신청 (applyForMeeting)")
    class ApplyForMeeting {

        @Test
        @DisplayName("성공: 신청 시 저장된 참여 ID를 반환한다")
        void applySuccess() {
            // given
            given(meetingPostRepository.findById(any())).willReturn(Optional.of(meetingPost));
            given(memberRepository.findById(any())).willReturn(Optional.of(applicant));
            given(participationRepository.existsByMemberIdAndMeetingPostId(any(), any())).willReturn(false);

            // save 시 DB가 채워주는 ID를 흉내내어 응답 매핑을 검증한다
            given(participationRepository.saveAndFlush(any(Participation.class))).willAnswer(invocation -> {
                Participation participation = invocation.getArgument(0);
                ReflectionTestUtils.setField(participation, "id", 500L);
                return participation;
            });

            // when
            Long participationId = participationService.applyForMeeting(requestDto, 1L);

            // then
            assertThat(participationId).isNotNull();
            assertThat(participationId).isEqualTo(500L);
            verify(participationRepository).saveAndFlush(any());
        }

        @Test
        @DisplayName("실패: 이미 신청한 모임에 재신청 시 ALREADY_PARTICIPATED 예외가 발생한다")
        void duplicateApplyFail() {
            // given
            given(meetingPostRepository.findById(any())).willReturn(Optional.of(meetingPost));
            given(memberRepository.findById(any())).willReturn(Optional.of(applicant));
            given(participationRepository.existsByMemberIdAndMeetingPostId(any(), any())).willReturn(true);

            // when & then
            assertThatThrownBy(() -> participationService.applyForMeeting(requestDto, 1L))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ALREADY_PARTICIPATED);
        }
    }

    @Nested
    @DisplayName("신청자 명단 조회 (getParticipants)")
    class GetParticipants {

        @Test
        @DisplayName("성공: 방장이 조회하면 신청자 리스트를 반환한다")
        void getParticipants_success() {
            // given
            Long postId = 100L;
            Long hostId = 999L;

            Participation participation = Participation.builder()
                    .member(applicant)
                    .meetingPost(meetingPost)
                    .status(ParticipationStatus.APPLIED)
                    .role(ParticipationRole.PARTICIPANT)
                    .joinReason("함께 스터디하고 싶어요")
                    .build();
            ReflectionTestUtils.setField(participation, "id", 500L);

            given(meetingPostRepository.findById(postId)).willReturn(Optional.of(meetingPost));
            given(participationRepository.findAllByMeetingPostId(postId)).willReturn(List.of(participation));

            // when
            List<ParticipationResponse> result = participationService.getParticipants(postId, hostId);

            // then
            assertThat(result.size()).isEqualTo(1);
            assertThat(result.get(0).getNickname()).isEqualTo("신청자");
        }

        @Test
        @DisplayName("실패: 방장이 아닌 유저가 접근하면 NOT_AUTHORIZED_PARTICIPATION 예외가 발생한다")
        void getParticipants_fail_notHost() {
            // given
            given(meetingPostRepository.findById(100L)).willReturn(Optional.of(meetingPost));

            // when & then
            assertThatThrownBy(() -> participationService.getParticipants(100L, 1L))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.NOT_AUTHORIZED_PARTICIPATION);
        }
    }

    @Nested
    @DisplayName("상태 변경 (updateParticipationStatus)")
    class UpdateParticipationStatus {

        @Test
        @DisplayName("성공: 방장이 승인하면 상태가 ACCEPTED로 변경되고 승인 알림이 발송된다")
        void updateStatus_success() {
            // given
            Long partId = 500L;
            Long hostId = 999L;

            Participation participation = Participation.builder()
                    .member(applicant)
                    .meetingPost(meetingPost)
                    .status(ParticipationStatus.APPLIED)
                    .build();
            ReflectionTestUtils.setField(participation, "id", partId);

            given(participationRepository.findMeetingPostIdById(partId)).willReturn(Optional.of(meetingPost.getId()));
            given(meetingPostRepository.findByIdForUpdate(meetingPost.getId())).willReturn(Optional.of(meetingPost));
            given(participationRepository.findByIdForUpdate(partId)).willReturn(Optional.of(participation));

            // when
            Long resultId = participationService.updateParticipationStatus(partId, "ACCEPTED", hostId);

            // then
            assertThat(resultId).isEqualTo(partId);
            assertThat(participation.getStatus()).isEqualTo(ParticipationStatus.ACCEPTED);
            verify(notificationService).createNotification(eq(applicant), contains("승인"), anyString());
        }

        @Test
        @DisplayName("성공: 방장이 거절하면 상태가 REJECTED로 변경되고 거절 알림이 발송된다")
        void updateStatus_rejected_success() {
            // given
            Long partId = 501L;
            Long hostId = 999L;
            int participantsBeforeReject = meetingPost.getCurrentParticipants();

            Participation participation = Participation.builder()
                    .member(applicant)
                    .meetingPost(meetingPost)
                    .status(ParticipationStatus.APPLIED)
                    .build();
            ReflectionTestUtils.setField(participation, "id", partId);

            given(participationRepository.findMeetingPostIdById(partId)).willReturn(Optional.of(meetingPost.getId()));
            given(meetingPostRepository.findByIdForUpdate(meetingPost.getId())).willReturn(Optional.of(meetingPost));
            given(participationRepository.findByIdForUpdate(partId)).willReturn(Optional.of(participation));

            // when
            Long resultId = participationService.updateParticipationStatus(partId, "REJECTED", hostId);

            // then
            assertThat(resultId).isEqualTo(partId);
            assertThat(participation.getStatus()).isEqualTo(ParticipationStatus.REJECTED);
            // 거절은 정원에 포함되지 않으므로 참여자 수가 늘어나면 안 된다
            assertThat(meetingPost.getCurrentParticipants()).isEqualTo(participantsBeforeReject);
            verify(notificationService).createNotification(eq(applicant), contains("거절"), anyString());
        }

        @Test
        @DisplayName("WAITING 상태에서 거절되어도 거절 알림이 발송된다")
        void updateStatus_rejectFromWaiting_success() {
            // given
            Long partId = 502L;
            Long hostId = 999L;

            Participation participation = Participation.builder()
                    .member(applicant)
                    .meetingPost(meetingPost)
                    .status(ParticipationStatus.WAITING)
                    .build();
            ReflectionTestUtils.setField(participation, "id", partId);

            given(participationRepository.findMeetingPostIdById(partId)).willReturn(Optional.of(meetingPost.getId()));
            given(meetingPostRepository.findByIdForUpdate(meetingPost.getId())).willReturn(Optional.of(meetingPost));
            given(participationRepository.findByIdForUpdate(partId)).willReturn(Optional.of(participation));

            // when
            participationService.updateParticipationStatus(partId, "REJECTED", hostId);

            // then
            assertThat(participation.getStatus()).isEqualTo(ParticipationStatus.REJECTED);
            verify(notificationService).createNotification(eq(applicant), contains("거절"), anyString());
        }

        @ParameterizedTest
        @ValueSource(strings = {"CANCELLED", "APPLIED", "WAITING", "ACSEPTED"})
        @DisplayName("승인/거절이 아닌 상태 값으로 변경을 요청하면 INVALID_PARTICIPATION_STATUS 예외가 발생하고 상태는 그대로다")
        void updateStatus_fail_notAllowedStatus_noStateChange(String status) {
            // when & then
            assertThatThrownBy(() -> participationService.updateParticipationStatus(502L, status, 999L))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_PARTICIPATION_STATUS);

            verifyNoInteractions(participationRepository, meetingPostRepository, notificationService);
        }


    }

    @Nested
    @DisplayName("참여 취소 (cancelParticipation)")
    class CancelParticipation {

        private Participation givenMyParticipation(ParticipationStatus status) {
            Participation p = Participation.builder()
                    .member(applicant)
                    .meetingPost(meetingPost)
                    .status(status)
                    .build();
            ReflectionTestUtils.setField(p, "id", 501L);

            given(participationRepository.findMeetingPostIdById(501L)).willReturn(Optional.of(100L));
            given(meetingPostRepository.findByIdForUpdate(100L)).willReturn(Optional.of(meetingPost));
            given(participationRepository.findByIdForUpdate(501L)).willReturn(Optional.of(p));
            return p;
        }



        @Test
        @DisplayName("신청 상태(APPLIED)에서 취소하면 CANCELLED가 되고 모임 인원은 그대로다")
        void cancel_success_applied_noCapacityChange() {
            // given
            // 인원 3으로 설정, 내 참가(501, applicant, APPLIED) 생성, 위 stub 3개
            ReflectionTestUtils.setField(meetingPost, "currentParticipants", 3);
            Participation p = givenMyParticipation(ParticipationStatus.APPLIED);

            // when
            participationService.cancelParticipation(501L, 1L);

            // then
            // myParticipation 상태가 CANCELLED, 인원이 여전히 3
            assertThat(p.getStatus()).isEqualTo(ParticipationStatus.CANCELLED);
            assertThat(meetingPost.getCurrentParticipants()).isEqualTo(3);
        }

        @Test
        @DisplayName("승인 상태(ACCEPTED)에서 취소하면 CANCELLED가 되고 모임 인원이 1 줄어든다")
        void cancel_success_accepted_decreasesParticipants() {
            // given
            // 인원 3으로 설정, 내 참가(501, applicant, ACCEPTED) 생성, 위 stub 3개
            ReflectionTestUtils.setField(meetingPost, "currentParticipants", 3);
            Participation p = givenMyParticipation(ParticipationStatus.ACCEPTED);

            // when
            participationService.cancelParticipation(501L, 1L);

            // then
            // 상태가 CANCELLED, 인원이 3에서 2로 감소
            assertThat(p.getStatus()).isEqualTo(ParticipationStatus.CANCELLED);
            assertThat(meetingPost.getCurrentParticipants()).isEqualTo(2);
        }

        @ParameterizedTest
        @ValueSource(strings = {"CANCELLED", "REJECTED"})
        @DisplayName("이미 취소했거나 거절된 신청을 취소하면 ALREADY_PROCESSED_PARTICIPATION 예외가 발생한다")
        void cancel_fail_alreadyProcessed(String statusName) {
            // given
            ParticipationStatus status = ParticipationStatus.valueOf(statusName);
            ReflectionTestUtils.setField(meetingPost, "currentParticipants", 3);
            Participation p = givenMyParticipation(status);

            // when & then
            // 예외 발생
            assertThatThrownBy(() -> participationService.cancelParticipation(501L, 1L))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ALREADY_PROCESSED_PARTICIPATION);

            // then (상태가 그대로인지, 인원도 그대로인지)
            assertThat(p.getStatus()).isEqualTo(status);
            assertThat(meetingPost.getCurrentParticipants()).isEqualTo(3);
        }

        @Test
        @DisplayName("타인의 participationId로 취소하면 예외가 발생하고 상태는 그대로다")
        void cancel_fail_notOwner_noStateChange() {
            Member a = Member.builder().id(2L).nickname("a").build();

            Participation myParticipation = Participation.builder()
                    .member(applicant)
                    .meetingPost(meetingPost)
                    .status(ParticipationStatus.APPLIED)
                    .build();

            Participation other = Participation.builder()
                    .member(a)
                    .meetingPost(meetingPost)
                    .status(ParticipationStatus.APPLIED)
                    .build();

            ReflectionTestUtils.setField(myParticipation, "id", 501L);
            ReflectionTestUtils.setField(other, "id", 502L);

            // given
            given(participationRepository.findMeetingPostIdById(502L)).willReturn(Optional.of(100L));
            given(meetingPostRepository.findByIdForUpdate(100L)).willReturn(Optional.of(meetingPost));
            given(participationRepository.findByIdForUpdate(502L)).willReturn(Optional.of(other));

            // when & then
            // 1) 1번 멤버가 502번 participationId로 cancelParticipation을 호출하면 예외가 발생해야 한다
            assertThatThrownBy(() -> participationService.cancelParticipation(502L, 1L))
                    .isInstanceOf(CustomException.class);
            // 2) 예외 후 myParticipation, other 둘 다 status가 APPLIED 그대로인지 확인
            assertThat(myParticipation.getStatus()).isEqualTo(ParticipationStatus.APPLIED);
            assertThat(other.getStatus()).isEqualTo(ParticipationStatus.APPLIED);
        }

        @Test
        @DisplayName("방장(ORGANIZER)은 자신의 참여를 취소할 수 없다")
        void cancelParticipation_organizer_forbidden() {
            Member host = Member.builder()
                    .id(1L).email("host@test.com").password("encoded").role(Role.ROLE_USER).build();
            MeetingPost post = mock(MeetingPost.class);
            Participation organizer = Participation.builder()
                    .member(host).meetingPost(post)
                    .role(ParticipationRole.ORGANIZER)
                    .status(ParticipationStatus.ACCEPTED)
                    .joinReason("모임 개설자 자동 등록")
                    .build();

            given(participationRepository.findMeetingPostIdById(10L)).willReturn(Optional.of(100L));
            given(meetingPostRepository.findByIdForUpdate(100L)).willReturn(Optional.of(post));
            given(participationRepository.findByIdForUpdate(10L)).willReturn(Optional.of(organizer));

            assertThatThrownBy(() -> participationService.cancelParticipation(10L, 1L))
                    .isInstanceOfSatisfying(CustomException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN_ACCESS)); // 개설자를 강퇴하면 에러가 나야한다.

            assertThat(organizer.getStatus()).isEqualTo(ParticipationStatus.ACCEPTED); // 상태는 ACCEPTED야 한다.
            verify(post, never()).removeParticipants();
        }

    }




}
