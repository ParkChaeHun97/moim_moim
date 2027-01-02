ALTER TABLE participation
    ADD CONSTRAINT uk_participation_member_meeting UNIQUE (member_id, meeting_post_id);