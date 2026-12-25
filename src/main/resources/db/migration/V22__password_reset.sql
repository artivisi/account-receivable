-- Self-service password reset for admin UI users.
--
-- A user asks for a link by email address, so the address identifies one user. It is optional: a
-- user without one resets through an ADMIN, as before. Stored in lower case.
alter table app_user add column email varchar(255);
create unique index uq_app_user_email on app_user (email) where email is not null;
alter table app_user add constraint chk_app_user_email_lower check (email = lower(email));

-- The mailed link carries a random token; only its SHA-256 is kept, so a database dump yields
-- nothing that resets a password. A user has at most one: asking again replaces it, and using it
-- removes it.
create table password_reset_token (
    id          varchar(36)  primary key,
    id_app_user varchar(36)  not null unique references app_user (id),
    token_hash  varchar(64)  not null unique,       -- hex SHA-256 of the token
    issued_at   timestamptz  not null,
    expires_at  timestamptz  not null,
    created_at  timestamptz  not null,
    updated_at  timestamptz  not null
);
