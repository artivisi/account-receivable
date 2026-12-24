-- API clients: who may call /api, and which of them issued an invoice or booked a payment.
--
-- Until now /api had no authentication, so nothing recorded which application made a call. A client
-- is one upstream application (or one operations script). It exchanges client_id + secret for a
-- short-lived token at /oauth2/token (OAuth 2.0 client credentials, RFC 6749 section 4.4) and sends
-- the token as a Bearer header.

create table api_client (
    id                varchar(36)  primary key,
    code              varchar(50)  not null unique,   -- short stable name; the audit actor of its calls
    name              varchar(150) not null,          -- what people call the application; shown in the UI
    client_id         varchar(64)  not null unique,
    secret_hash       varchar(255) not null,          -- bcrypt; the secret itself is shown once, at creation or rotation
    enabled           boolean      not null,
    secret_rotated_at timestamptz  not null,
    created_at        timestamptz  not null,
    updated_at        timestamptz  not null
);

-- Tokens are opaque and stored hashed: a database dump yields nothing that can be replayed, and
-- disabling a client or rotating its secret removes its tokens at once.
create table api_token (
    id            varchar(36)  primary key,
    id_api_client varchar(36)  not null references api_client (id),
    token_hash    varchar(64)  not null unique,       -- hex SHA-256 of the token
    expires_at    timestamptz  not null,
    created_at    timestamptz  not null,
    updated_at    timestamptz  not null
);
create index idx_api_token_client on api_token (id_api_client);
create index idx_api_token_expires on api_token (expires_at);

-- The application that issued the invoice over the API. Null for invoices issued in the admin UI,
-- by bulk upload, over the async contract, or before clients existed.
alter table invoice add column id_api_client varchar(36) references api_client (id);
create index idx_invoice_api_client on invoice (id_api_client) where id_api_client is not null;

-- The upstream application's own record of the payment, reported by that application.
alter table cash_application add column upstream_booked_at timestamptz;
alter table cash_application add column upstream_transaction_id varchar(100);
alter table cash_application add column id_upstream_client varchar(36) references api_client (id);
alter table cash_application add constraint chk_cash_application_upstream_booked check (
    (upstream_booked_at is null and upstream_transaction_id is null and id_upstream_client is null)
    or (upstream_booked_at is not null and upstream_transaction_id is not null and id_upstream_client is not null));

comment on column cash_application.upstream_transaction_id is
    'Id of the transaction under which the upstream application booked this payment, as that application reported it.';
