-- The application that sends bills of this type: one of the registered API clients.
--
-- A request for a bill does not say which application sent it, and an upstream that arrives through
-- an intermediary shows the intermediary as the caller. Where each application bills its own types,
-- the type is what identifies the sender, so it is recorded here once and every invoice of the type,
-- past and future, shows it. It points at api_client so that an application exists once: the record
-- that names the source of a bill is the record whose credentials that application calls with.
-- Null where a type is not tied to one application.
alter table invoice_type add column id_source_client varchar(36) references api_client (id);

comment on column invoice_type.id_source_client is
    'The API client (upstream application) that sends bills of this type. Null when not tied to one application.';
