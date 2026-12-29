package com.example.backend.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MeetingPostTest {

    @Test
    @DisplayName("참여 인원이 0일 때 감소시키면 예외가 발생하고 인원은 그대로다")
    void removeParticipants_atZero_throwsException() {
        MeetingPost post = MeetingPost.builder()
                .title("제목").description("설명").capacity(5).build();
        post.removeParticipants();   // 기본값 1 → 0

        assertThatThrownBy(post::removeParticipants)
                .isInstanceOf(IllegalStateException.class);
        assertThat(post.getCurrentParticipants()).isZero();
    }
}