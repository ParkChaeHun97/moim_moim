### SSE 알림 전송 실패가 참여 승인 트랜잭션을 롤백시키던 문제

**문제**
`SseService.send()`가 연결이 끊긴 상태(`IOException`)에서 `CustomException(SSE_SEND_ERROR)`을 던지고 있었다.
이 예외는 `NotificationService.createNotification()`을 거쳐 `ParticipationService`의 `@Transactional` 메서드(`applyForMeeting`, `updateParticipationStatus`)까지 그대로 전파되어,
알림 전송 실패만으로 정상적인 참가 신청/승인 처리 자체가 롤백되는 구조였다. SSE는 있으면 좋은 부가 기능일 뿐인데, 그게 핵심 비즈니스 로직의 성패를 좌우하고 있었던 것. 이미 배포되어 운영 중이던 코드였고,
ADR 문서가 실제 코드와 일치하는지 검증하는 작업 중에 발견했다.

**조치**
알림을 호출하는 쪽(`ParticipationService`)에서 예외를 방어적으로 try-catch하는 방법도 검토했으나,
호출부가 늘어날 때마다 매번 방어 코드를 잊지 않고 넣어야 하는 임시방편이라 기각했다. 대신 알림을 보내는 쪽(`SseService`) 자체를 애초에 실패해도 괜찮은 구조(best-effort)로 바꾸는 방법을 택해,
`IOException` 발생 시 예외를 던지지 않고 로그만 남기도록 변경했다. 더 이상 쓰이지 않는 `ErrorCode.SSE_SEND_ERROR`도 함께 제거했다. (커밋 [`4837933`](https://github.com/ParkChaeHun97/moim_moim/commit/4837933))

**결과**
끊긴 SSE 연결이 있어도 참여 승인 트랜잭션이 정상 커밋되고 알림도 함께 저장됨을 증명하는 통합 테스트(`ParticipationSseFailureTest`)를 추가해 검증했다.
`SseServiceTest`에도 IOException이 호출자에게 전파되지 않고 emitter만 정리되는지 확인하는 테스트를 추가했다.

---

### 리프레시 토큰 쿠키 SameSite 이중 설정 (죽은 코드)

**문제**
`AuthController`의 `login()`, `reissue()`에서 `ResponseCookie` 빌더 체이닝 중 `.sameSite("None")`을 호출한 뒤 바로 다음 줄에서 `.sameSite("Strict")`로 덮어쓰고 있었다.
빌더 패턴이라 마지막 호출만 적용되므로 실제로는 항상 `Strict`만 걸렸고, `None` 설정과 그 옆 주석은 코드만 존재하고 동작하지 않는 죽은 코드였다.
실제 사용자가 겪는 문제는 아니었고, ADR 문서가 실제 코드와 일치하는지 대조 검증하던 중에 발견했다.

**조치**
프론트엔드는 운영에서는 Nginx, 로컬에서는 Vite 프록시를 통해 항상 API와 동일 출처로 통신하는 구조라 크로스 사이트 쿠키 전송(`SameSite=None`)이 애초에 불필요했다.
죽은 `None` 설정과 관련 주석을 제거하고, `Strict` 하나로 코드와 실제 동작·의도를 일치시켰다. 동작 자체는 원래도 Strict였으므로 기능 변화는 없다. (커밋 [`1324e61`](https://github.com/ParkChaeHun97/moim_moim/commit/1324e61))

**결과**
로그인/재발급 응답의 `Set-Cookie`가 `SameSite=Strict`로만 설정되고 `None`은 포함되지 않는지 검증하는 테스트를 추가했다.
재발급(`reissue`) API는 이전까지 테스트 자체가 없었어서, 이번에 처음 테스트를 붙였다.

---

### SSE 연결이 끊긴 뒤 재연결을 시도하지 않던 문제

**문제**
클라이언트(`Header.jsx`)의 `EventSource.onerror`가 `close()`만 호출하고 재연결을 전혀 시도하지 않았다.
서버 쪽 SSE 타임아웃(1시간)이나 네트워크 순단으로 연결이 한 번 끊기면, 사용자가 새로고침하기 전까지 실시간 알림을 전혀 못 받는 상태였다.
브라우저의 EventSource 네이티브 재연결에 맡기는 방법도 있었지만, 그건 끊긴 시점의(만료됐을 수 있는) 토큰을 그대로 재사용해서 재연결 자체가 실패하는 구조였다.

**조치**
클라이언트에서 `onerror` 시 명시적으로 `close()`한 뒤, `localStorage`의 최신 access token으로 지수 백오프(1s→2s→4s→...최대 30s)를 두고 재연결하도록 수정했다.
연결 성공 시 백오프 카운터를 초기화하고, 로그아웃/언마운트 시 예약된 재연결 타이머도 함께 정리해 메모리 누수를 방지했다.
서버 쪽에는 클라이언트 JS 재연결 로직이 어떤 이유로든 동작하지 않는 극단적 상황에 대한 방어선으로, `SseService`에서 SSE `retry` 필드(`reconnectTime`)를 3초로 명시했다. (커밋 [`5b756ab`](https://github.com/ParkChaeHun97/moim_moim/commit/5b756ab))

**결과**
프론트엔드는 별도 테스트 프레임워크가 없어 lint(eslint)와 프로덕션 빌드(vite build)로 검증했고, 백엔드는 기존 SSE 테스트 스위트가 회귀 없이 통과하는지 확인했다.

---

### 참여 신청 거절 시 알림이 발송되지 않던 누락

**문제**
`ParticipationService.updateParticipationStatus()`가 `ACCEPTED`로 상태가 바뀔 때만 신청자에게 알림을 보내고 있었다.
`REJECTED`로 바뀔 때는 알림 생성 로직 자체가 없어서, 신청자는 거절당한 사실을 실시간 알림으로도 목록 조회로도 확인할 방법이 없었다.
승인 케이스만 구현하고 거절 케이스를 빠뜨린, 분기 하나가 통째로 없던 경우.

**조치**
승인 알림과 동일한 패턴(`notificationService.createNotification()` 재사용)으로 `REJECTED` 분기를 추가했다.
정원 처리(`addParticipant`)는 승인 시에만 필요한 로직이라 그대로 두고, 알림 발송만 추가했다. (커밋 [`8ab73e2`](https://github.com/ParkChaeHun97/moim_moim/commit/8ab73e2))

**결과**
`updateParticipationStatus`에 대한 테스트를 보강했다: 승인 시 "승인" 문구가 포함된 알림이 발송되는지 검증을 추가하고,
`APPLIED→REJECTED`, `WAITING→REJECTED` 두 케이스 모두 거절 알림이 발송되면서 참여자 수(정원 카운트)는 변하지 않는지 확인하는 테스트를 추가했다.

---

### 엉뚱한 파라미터-값 불일치로 조회하던 실수

**문제**
`findByIdForUpdate(meetingPostId)`처럼 파라미터 이름과 실제 넘긴 값의 의미가 다른 코드를 작성했다. Long 타입끼리라 컴파일러가 잡아내지 못하는 실수였다.

**조치**
참가 취소 기능의 동시성 테스트(`ParticipationConcurrencyTest`)를 짜는 과정에서 발견해 바로잡았다. (커밋 [`1d95770`](https://github.com/ParkChaeHun97/moim_moim/commit/1d95770))

**결과**
타입 시스템이 못 잡는 실수는 결국 테스트로 검증해야 한다는 걸 다시 확인했다.

---

### JPQL에서 연관 엔티티와 ID를 직접 비교

**문제**
`WHERE p.member = :memberId`처럼 엔티티 필드와 Long 값을 비교하는 JPQL을 작성해 `InvalidDataAccessApiUsageException`이 발생했다.

**조치**
`p.member.id = :memberId`로 명시적으로 id 필드까지 접근하도록 수정했다. (커밋 [`1d95770`](https://github.com/ParkChaeHun97/moim_moim/commit/1d95770))

**결과**
JPQL에서 연관 엔티티는 필드 자체가 아니라 식별자까지 명시해서 비교해야 한다는 걸 확인했다.

---

### 테스트 setUp()의 중복 저장으로 데이터 정합성 붕괴

**문제**
동일 엔티티를 반복문 안에서 두 번 저장하는 실수로 테스트 데이터 개수가 의도한 것의 2배가 되었고, 이로 인해 무관해 보이는 다른 테스트까지 함께 실패했다.

**조치**
`setUp()`의 저장 로직을 점검해 중복 저장 지점을 제거했다. (커밋 [`1d95770`](https://github.com/ParkChaeHun97/moim_moim/commit/1d95770))

**결과**
동시성 테스트처럼 정확한 데이터 상태를 전제로 하는 테스트는, 증상이 엉뚱한 곳에서 나타나더라도 `setUp()` 자체의 정합성을 먼저 의심해야 한다는 교훈을 얻었다.

---

### 참가 취소 후 프론트 화면이 갱신되지 않던 문제

**문제**
취소 API는 성공하는데 마이페이지 카드가 새로고침 전까지 사라지지 않았다.

**조치**
"안 사라진다"는 현상만 보고 프론트 코드부터 의심했지만, 실제 원인은 백엔드 조회 쿼리(`findAllAppliedByMemberId`)가 `Participation` 상태와 무관하게 전체 이력을 반환하고 있었던 것이었다.
다만 이건 버그가 아니라, 참가 취소를 삭제 대신 상태 전이(`CANCELLED`)로 처리하기로 한 [ADR-006](./docs/adr) 결정의 취지(이력 보존)와 맞는 동작이라 판단해 백엔드 쿼리는 그대로 두기로 했다.
대신 프론트에서 즉시 제거(filter) 대신 상태만 갱신(map)하는 방식으로 로컬 state를 바꾸고, `CANCELLED` 상태에 대한 뱃지("🚫 취소함")를 추가하고 취소 버튼은 `APPLIED`/`ACCEPTED` 상태일 때만 노출되도록 조건부 처리했다. (커밋 [`ad6d447`](https://github.com/ParkChaeHun97/moim_moim/commit/ad6d447))

**결과**
증상의 위치와 원인의 위치가 다를 수 있다는 걸 다시 확인했고, 원인이 백엔드에 있다고 해서 항상 백엔드를 고쳐야 하는 건 아니라는 것도 함께 판단했다.

---

### 모임 상세·목록 API 응답에 작성자 이메일이 노출되던 문제

**문제**
`MeetingDetailResponse`와 `MeetingListResponse`에 `creatorEmail`이 포함되어 있어, 로그인하지 않은 사용자를 포함한 누구나 개발자도구로 모임 작성자의 이메일을 볼 수 있었다.
프론트 상세 화면은 이 값을 작성자 표시로 그대로 쓰고 있었다. 이메일은 로그인 ID이기도 해서, 노출되면 계정 ID가 공개되는 셈이라 무차별 대입 공격의 표적이 될 수 있다.
인증 구조를 도식화하며 API 응답을 직접 확인하던 중에 발견했다. 같은 작업에서 목록 변환(`MeetingListResponse.from`)이 이메일 줄에서는 작성자 null을 처리하면서 바로 아래 닉네임 줄에서는 처리하지 않아,
작성자가 null이면 NPE가 날 수 있다는 점도 확인했다.

**조치**
두 응답 DTO에서 `creatorEmail`을 제거하고 작성자 표시를 `creatorNickname`으로 바꿨다. 프론트 상세 화면의 작성자 표시도 닉네임으로 변경했고, 목록 화면은 이미 닉네임만 쓰고 있어 수정이 필요 없었다.
목록 변환은 작성자와 닉네임 null을 한 번에 처리해 "탈퇴한 사용자"로 표시하도록 정리했다.
참가자 목록(`ParticipationResponse`)의 이메일 노출은 방장에게 신청자 이메일이 꼭 필요한지 결정한 뒤 별도로 처리한다.(커밋 `faf80fa1, bfb7b21`)

**결과**
`MeetingListResponseTest`를 추가해, 변환 결과를 직렬화한 JSON에 작성자 이메일 **값**이 포함되지 않는지와 작성자가 null이어도 예외 없이 "탈퇴한 사용자"로 변환되는지를 검증했다.
필드 이름이 아니라 값 기준으로 확인하므로 필드명을 바꿔 다시 노출해도 잡아낸다. 상세 응답은 컨트롤러 테스트에서 닉네임이 포함되고 `creatorEmail` 필드가 없음을 검증했다.

---

### 로그인·재발급 응답 body에 리프레시 토큰이 함께 내려가던 문제

**문제**
`AuthController`의 `login()`과 `reissue()`가 서비스에서 받은 `TokenResponseDto`를 그대로 반환해, 리프레시 토큰이 `HttpOnly` 쿠키와 JSON body 양쪽으로 전달되고 있었다.
body로도 내려가면 JavaScript에서 읽을 수 있어서, 쿠키를 `HttpOnly`로 설정해 XSS로부터 보호하려던 의도가 무력화된다. 프론트는 `accessToken`만 읽고 있어 불필요한 노출이었다.
로그인 흐름을 직접 도식화하며 DTO와 응답 body를 비교하다가 발견했다.

**조치**
응답 전용 DTO `AccessTokenResponse`(`accessToken`만 보유)를 새로 만들어 로그인·재발급 모두 이 DTO를 반환하도록 바꿨다.
`TokenResponseDto`는 서비스 내부(쿠키 생성, Redis 저장)에서만 쓰도록 유지했다. 필드에 `@JsonIgnore`를 붙이는 방법도 검토했으나,
한 클래스가 내부용과 응답용을 겸하게 되고 이후 JSON 직렬화를 쓰는 곳이 생기면 값이 조용히 사라질 수 있어 기각했다. (커밋 `3906e4e7`)

**결과**
`AuthControllerTest`에 로그인·재발급 각각 테스트를 추가했다. 서비스가 리프레시 토큰 값 `RT-VALUE`를 반환하도록 두고,
응답 body에는 그 값이 없고 `Set-Cookie`에는 있으며 `HttpOnly`, `Secure`가 설정되는지 값 기준으로 검증했다.

---

### 로그인 실패 응답으로 가입 여부가 드러나던 문제 (계정 열거)

**문제**
이메일이 없으면 `MEMBER_NOT_FOUND`(404, `MEMBER_001`), 비밀번호가 틀리면 `INVALID_PASSWORD`(401, `AUTH_001`)를 반환해 상태 코드와 에러 코드가 달랐다.
그래서 응답만 비교해도 특정 이메일의 가입 여부를 확인할 수 있었다.

**조치**
두 경우를 하나의 에러 코드 `INVALID_CREDENTIALS`(401, `AUTH_001`, "이메일 또는 비밀번호가 올바르지 않습니다.")로 통일했다. 상태 코드는 404가 아닌 401로 정했다.
404는 "리소스 없음"을 뜻해 비밀번호 오류와 어울리지 않고, 프론트의 재발급 인터셉터는 로그인 URL을 제외하고 있어 401로 통일해도 충돌하지 않는다.
한계로, 회원가입의 이메일 중복 확인 API로는 가입 여부를 여전히 확인할 수 있어 요청 횟수 제한으로 완화할 예정이고,
존재하지 않는 이메일은 비밀번호 해시 비교를 건너뛰어 응답 시간이 달라지는 점은 아직 처리하지 않았다. (커밋 `010b3f4b`)

**결과**
`AuthServiceTest`에 이메일이 없는 경우도 비밀번호 불일치와 같은 `INVALID_CREDENTIALS` 예외가 발생하는지, 로그인 실패 시 리프레시 토큰이 저장되지 않는지를 검증하는 테스트를 추가했다.


---

### 참여 상태 변경 API가 승인/거절 외의 상태도 받아들이던 문제

**문제**
`PATCH /participations/{id}/status`는 컨트롤러 주석에 "ACCEPTED 또는 REJECTED"라고 적혀 있었지만, 서비스(`updateParticipationStatus`)는 문자열이 `ParticipationStatus` enum에 존재하는지만 확인했다.
그래서 방장이 `CANCELLED`, `APPLIED`, `WAITING`을 보내도 그대로 통과해, 방장이 신청자를 "신청자 본인이 취소함" 상태로 바꿀 수 있었다.
참가 취소 요청자 검증을 점검하던 중 같은 서비스의 상태 검증도 API 계약과 어긋나 있다는 것을 발견했다.

**조치**
`valueOf` 변환 직후, DB 조회와 락을 잡기 전에 허용 상태를 검사하도록 했다. 상태가 `ACCEPTED`도 `REJECTED`도 아니면 `INVALID_PARTICIPATION_STATUS`(400)를 던진다.
처음에는 `WAITING`, `APPLIED`, `CANCELLED`를 막는 블랙리스트로 작성했으나, 강퇴 같은 새 상태가 enum에 추가되면 검사를 고치지 않는 한 자동으로 통과하므로 허용값만 명시하는 화이트리스트로 바꿨다.
정렬을 단순화하려고 `try/catch`를 걷어내는 안도 검토했으나, enum에 없는 문자열(`ACSEPTED` 등)이 `IllegalArgumentException`으로 터져 전역 핸들러에서 500이 되므로 기존 변환 `try/catch`는 유지했다. (커밋 `75502a86`)

**결과**
`ParticipationServiceTest`에 `CANCELLED`, `APPLIED`, `WAITING`을 `@ParameterizedTest`로 검증하는 테스트를 추가했다.
에러 코드가 `INVALID_PARTICIPATION_STATUS`인지 확인하고, `verifyNoInteractions`로 repository와 알림 서비스가 호출되지 않았음(락 이전에 거부됨)도 확인한다.
수정 전에는 stub이 없어 `PARTICIPATION_NOT_FOUND`가 던져지며 실패해, 예외 타입만 검사했다면 엉뚱한 이유로 통과했을 테스트를 에러 코드 검증으로 정확히 잡아냈다.
이번 작업으로 "예외가 발생한다"가 아니라 "의도한 이유로 예외가 발생한다"를 검증해야 한다는 점, 그리고 블랙리스트보다 화이트리스트가 변경에 안전하다는 점을 확인했다.

---

### 참가 취소 API가 요청한 participationId의 소유자를 검증하지 않던 문제

**문제**
`cancelParticipation(participationId, memberId)`는 `participationId`로 어떤 모임인지(`meetingPostId`)만 조회하고, 취소 대상은 `memberId + meetingPostId` 조합으로 다시 찾았다.
그래서 요청한 `participationId`가 로그인한 사용자의 것인지 확인하지 않았다.
같은 모임에 참가한 영희가 다른 참가자의 ID로 취소를 요청해도 다른 사람의 참가는 그대로 두고 영희 본인의 참가가 취소됐다.
요청한 대상과 실제로 취소되는 대상이 달라지는 API 계약 위반이었다.

**조치**
`findByMemberIdAndMeetingPostIdForUpdate` 대신 이미 있던 `findByIdForUpdate(participationId)`로 요청한 참가를 직접 락 조회하고,
소유자 ID와 요청자 `memberId`를 `equals`로 비교하도록 바꿨다. 소유자가 다르면 `PARTICIPATION_NOT_FOUND`를 던진다.
403 대신 404를 택한 것은 다른 사람의 참가 ID가 존재하는지 드러내지 않기 위해서다(로그인 실패 응답을 통일한 방향과 같다).
락 순서(MeetingPost → Participation)는 그대로 유지해 데드락 회피 설계를 건드리지 않았다. (커밋 `2e6f49c6`)

**결과**
`ParticipationServiceTest`에 같은 모임의 두 참가(501, 502)를 만들고 1번 멤버가 502번으로 취소를 요청하면 예외가 발생하고 두 참가의 상태가 모두 `APPLIED`로 유지되는지 검증하는 테스트를 추가했다.
수정 전에는 예외 없이 1번의 참가가 취소돼 이 테스트가 실패(red)했고, 수정 후 통과(green)했다.
mock 기반 테스트는 서비스가 호출하는 repository 메서드에 묶여 있어서, 조회 메서드를 바꾸자 기존 stub이 `UnnecessaryStubbingException`으로 지적됐고 stub도 함께 바꿔야 했다.

---

### 참가자 목록 응답에 신청자 이메일이 노출되던 문제

**문제**
방장 전용 참가자 목록 API(`getParticipants`)가 반환하는 `ParticipationResponse`에 신청자의 `email`이 포함되어 있었다.
이메일은 로그인 ID이기도 한데, 신청자는 방장에게 이메일을 공개하는 데 동의한 적이 없다. 방장 권한 검사는 있어서 아무나 볼 수는 없었지만,
방장 계정이 탈취되거나 방장이 악의적이면 모임에 신청한 사람들의 로그인 ID가 한꺼번에 모일 수 있었다.
앞서 모임 상세·목록 응답에서 작성자 이메일을 제거하면서 "방장에게 신청자 이메일이 꼭 필요한지 결정한 뒤 별도로 처리"하기로 남겨 둔 항목이었다.
이 서비스에서는 이메일로 모임 연락을 하는 흐름이 없었고, 프론트의 참가자 화면도 `email`을 사용하지 않았다.

**조치**
`ParticipationResponse`에서 `email` 필드와 변환 코드(`.email(m.getEmail())`)를 삭제했다. `from`에서만 지우고 필드를 남기면 응답 JSON에 `"email": null`이 계속 나가고 나중에 값을 다시 채우기 쉬워서, 필드 선언까지 제거했다.
방장이 신청 내용을 판단하는 데 필요한 닉네임, 신청 사유, 신청 시각, `memberId`(이후 강퇴 기능에 필요)는 그대로 유지했다.
프론트는 참가자 이메일을 쓰는 곳이 없어 수정이 필요 없었다. (커밋 `7e1e1717`)

**결과**
`ParticipationResponseTest`를 추가해, 변환 결과를 직렬화한 JSON에 신청자 이메일 **값**이 포함되지 않는지 검증했다.
필드 이름이 아니라 값 기준이라 필드명을 바꿔 다시 노출해도 잡아낸다. 닉네임이 JSON에 들어 있는지도 함께 확인해,
직렬화가 비어 있어서 `doesNotContain`이 우연히 통과하는 일을 막았다. 수정부터 하고 테스트를 쓴 탓에 처음에는 실패하는 것을 보지 못했는데,
변환 코드에 `.email(...)`을 일부러 되돌려 테스트가 실제로 실패하는지 확인한 뒤 다시 지웠다.---

---

### 닉네임 중복 가입이 가능하고 동시 가입에서 검사가 뚫리던 문제

**문제**
`member.nickname`에 unique 제약이 없어 같은 닉네임(대소문자만 다른 경우 포함)으로 가입할 수 있었다. 닉네임은 모임과 참가자 목록에서 사람을 구분하는 표시값이라 중복되면 누가 누구인지 알 수 없다.
정책은 "공백 불가, 한글·영문·숫자 2~10자, 대소문자를 구분하지 않고 중복 불가"로 정했다. 서비스에서 `exists`로 먼저 검사해도 "확인 후 저장"(check-then-act) 사이에 다른 요청이 끼어들 수 있어, 동시에 가입하면 둘 다 검사를 통과할 수 있었다.

**조치**
1. 가입 시 `existsByNicknameIgnoreCase`로 중복을 검사하고 `DUPLICATE_NICKNAME`(409)을 반환한다. 이 메서드는 `upper()` 비교라서 DB 콜레이션에 의존하지 않는다. (커밋 `6981fa6`)
2. 동시 가입은 DB가 최종적으로 막도록 `uk_member_nickname` unique 제약을 Flyway `V7`과 엔티티(`@Table`)에 함께 추가했다. 테스트(H2)는 엔티티 선언으로 스키마를 만들기 때문에 엔티티에도 필요했다. 운영 MySQL의 닉네임 컬럼은 `_ci` 콜레이션이라 unique도 대소문자를 구분하지 않아 서비스 검사와 정책이 일치한다. (커밋 `3317e21`)
3. `saveAndFlush`를 `try/catch`로 감싸 `DataIntegrityViolationException` 중 닉네임 제약 이름이 포함된 경우만 `DUPLICATE_NICKNAME`으로 바꾸고, 그 외 제약 위반은 그대로 던진다. `save`는 커밋 시점에 INSERT가 나가 예외를 `try` 안에서 못 잡기 때문에 `saveAndFlush`를 썼다. (커밋 `ff37d821`)
   적용 전에 운영 DB와 개발 DB에서 대소문자 무시 중복을 조회했다. 운영은 없었고, 개발 DB는 두 쌍이 있어 뒤에 가입한 쪽의 닉네임을 바꿔 정리한 뒤 V7을 적용했다.

**결과**
같은 닉네임으로 10개 스레드가 동시에 가입하는 `AuthConcurrencyTest`를 먼저 썼다. unique가 없을 때는 10명이 모두 가입에 성공해 실패했다(빨강). unique만 추가하면 1명만 저장되지만 나머지 9명은 `DataIntegrityViolationException`으로 실패해 500이 될 수 있었고, 예외 변환까지 넣은 뒤 1명 성공·9명 `DUPLICATE_NICKNAME`으로 통과했다.
대소문자 무시는 `@DataJpaTest`로 "Tester"를 저장한 뒤 "tester", "TESTER"가 조회되는지 검증했다.
남은 과제: 이메일 unique 위반은 아직 변환하지 않아, 동시 가입에서 이메일이 겹치면 500이 날 수 있다.


---

### 서버 검증 어노테이션이 동작하지 않던 문제 (`@Valid` 누락)

**문제**
`RegisterRequest`에 `@NotBlank`/`@Pattern`을 붙였는데 컨트롤러 파라미터에 `@Valid`가 없어 검증이 전혀 실행되지 않았다.
이메일과 비밀번호 규칙은 서버 검증 없이 프런트 화면에만 의존하고 있었고, API를 직접 호출하면 형식 규칙을 우회할 수 있었다.

**조치**
`AuthController.register`의 `@RequestBody`에 `@Valid`를 추가했다. (커밋 `e4415d4`)

**결과**
잘못된 닉네임(`a`, `가 나`, ` 홍길동`, `abcdefghijk`, `닉네임!`)이 400을 반환하고 서비스가 호출되지 않는지(`verifyNoInteractions`) 파라미터화 테스트로 검증했다.
`@Pattern`을 지우면 이 테스트가 실패하는 것도 확인했다. 
이메일·비밀번호의 서버 검증은 아래 항목에서 추가했다.

---

### 회원가입 이메일·비밀번호 검증이 프런트에만 있던 문제

**문제**
이메일 형식과 비밀번호 8자 이상 검사가 프런트(`RegisterForm.jsx`)에만 있었다.
`RegisterRequest`에는 이메일·비밀번호 검증이 없어서, API를 직접 호출하면 형식이 잘못된 이메일, 100자를 넘는 이메일, 64자를 넘는 비밀번호도 가입됐다.

**조치**
`RegisterRequest`에 프런트와 같은 규칙을 서버 검증으로 추가했다.
- 이메일: `@NotBlank`, `@Size(max = 100)`, `@Pattern`(공백·`@` 제외 형식)
- 비밀번호: `@NotBlank`, `@Size(min = 8, max = 64)` (BCrypt가 72바이트까지만 쓰므로 그 안쪽으로 제한)

프런트 입력에도 `maxLength`를 같은 값으로 맞췄다.

**결과**
경계값을 파라미터화 테스트로 검증했다. 비밀번호 7/8자, 64/65자, 공백뿐인 값, 이메일 `abc`, `a@`, `a@b`, 공백 포함, `@` 두 개, 100/101자를 확인했고,
실패 케이스는 400을 반환하며 서비스를 호출하지 않는다(`verifyNoInteractions`). 어노테이션을 지우면 해당 케이스가 실패하는 것도 확인했다.

---

### 동시 가입 시 이메일 unique 위반이 500으로 응답되던 문제

**문제**
같은 이메일로 동시에 가입하면 한 요청만 성공하고 나머지는 409가 아닌 500이 반환됐다.
`existsByEmail` 확인 후 저장하는 구조라 두 요청이 동시에 확인을 통과할 수 있었고,
DB unique가 중복 저장은 막았지만 `DataIntegrityViolationException`이 비즈니스 예외로 변환되지 않았다. 닉네임에서 겪은 문제와 같은 패턴이다.

**조치**
`AuthService.register`의 `DataIntegrityViolationException` 처리에 이메일 분기를 추가해 `DUPLICATE_EMAIL`(409)로 변환했다.
닉네임 제약(`uk_member_nickname`)을 먼저 검사하고, 이메일 제약은 이름을 따로 지정하지 않아 메시지의 컬럼명(`email`)으로 구분했다. DB 스키마 변경은 없다.

**결과**
같은 이메일(닉네임은 각각 다름)로 10개 스레드가 동시에 가입하는 테스트(`AuthConcurrencyTest`)를 추가했다.
성공 1건, `DUPLICATE_EMAIL` 9건, 저장된 회원 1명, 예상 밖 예외 없음을 확인했다. 변환 분기를 제거하면 테스트가 실패하는 것도 확인했다(red → green).


### 로그인 시도 횟수 제한이 없던 문제 (무차별 대입 가능)

**문제**
로그인 API에 시도 횟수 제한이 없어서, 같은 계정에 비밀번호를 무한히 대입할 수 있었다. 없는 이메일과 틀린 비밀번호는 같은 에러로 통일했지만, 시도 자체를 막지는 못했다.

**조치**
이메일과 IP 조합을 기준으로 로그인 실패 횟수를 Redis에 기록하고, 5회 연속 실패하면 15분 동안 로그인을 막도록 했다(429, `AUTH_005`).
- 카운터는 `RL:login:{이메일}:{IP}` 키에 `INCR`로 올리고, 실패할 때마다 TTL을 15분으로 갱신한다. 마지막 실패로부터 15분이 잠금 시간이 된다.
- 로그인에 성공하면 카운터를 지운다. 잠금 중의 시도는 카운트하지 않아 잠금이 연장되지 않는다.
- 없는 이메일도 같은 방식으로 카운트해서 계정 존재 여부가 드러나지 않게 했다.
- 이메일은 공백 제거와 소문자 변환으로 정규화해 키를 만든다. DB의 이메일 비교가 대소문자를 구분하지 않아, 정규화하지 않으면 대소문자를 바꿔 제한을 우회할 수 있기 때문이다.
- 클라이언트 IP는 nginx가 `proxy_set_header`로 덮어써서 넘기는 `X-Real-IP`를 쓴다. `X-Forwarded-For`는 클라이언트가 보낸 값 뒤에 이어 붙는 방식이라 맨 앞 값을 위조할 수 있어서 쓰지 않았다.

**결과**
Redis 접근을 `LoginAttemptRepository` 인터페이스 뒤로 빼서, 카운터 로직을 가짜 저장소로 단위 테스트했다(4/5회 실패 경계, 성공 시 초기화, IP별 분리, 이메일 정규화, 잠금 시간 전달).
`AuthService`는 차단 중이면 회원 조회 없이 429, 실패와 성공 시 기록과 초기화가 호출되는지를 모킹으로 검증했다.
로컬에서 5회 실패 후 429, 키 삭제 후 정상 로그인을 확인했다.
배포 전에는 nginx 로그의 접속 주소가 도커 내부 주소가 아닌 실제 클라이언트 IP인지, 백엔드 포트가 외부에 공개되어 있지 않은지를 확인했다.