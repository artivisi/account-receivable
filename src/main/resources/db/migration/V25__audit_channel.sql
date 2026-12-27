-- How a change reached the application: the admin UI, the REST API, a Kafka command, the gateway's
-- webhook, or the application's own background work. Rows written before this stay null: the
-- channel was not recorded and is not guessed afterwards.
alter table audit_event add column channel varchar(20);
alter table audit_event add constraint chk_audit_event_channel
    check (channel in ('UI', 'API', 'KAFKA', 'WEBHOOK', 'INTERNAL'));
create index idx_audit_event_channel on audit_event (channel, created_at);

-- The producer a command names for itself. Null for commands received before this column.
alter table contract_command add column producer varchar(64);
