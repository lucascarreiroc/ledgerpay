-- A transfer between two accounts of the same person notifies that person twice for one event:
-- "sent" and "received". Uniqueness is per notification type, which still makes redelivery harmless.
ALTER TABLE notifications DROP CONSTRAINT uq_notification_event_user;
ALTER TABLE notifications ADD CONSTRAINT uq_notification_event_user_type UNIQUE (event_id, user_id, type);
