-- Permissions are granted to each user directly; roles are gone. A deployment has a handful of
-- users, so a role was a named bundle with one exception beside it (resolve_unapplied_cash).
-- Every existing user keeps exactly the access the role gave.
create table app_user_permission (
    id_app_user varchar(36) not null references app_user (id),
    permission  varchar(40) not null,
    primary key (id_app_user, permission),
    constraint chk_app_user_permission check (permission in (
        'VIEW_RECEIVABLES', 'MANAGE_RECEIVABLES', 'RECORD_PAYMENT', 'CREDIT_AND_WRITE_OFF',
        'RESOLVE_UNAPPLIED_CASH', 'MANAGE_USERS', 'MANAGE_API_CLIENTS', 'API_CLIENT_CREDENTIALS'))
);

insert into app_user_permission (id_app_user, permission)
select u.id, m.permission
from app_user u
join (values
    ('ADMIN', 'VIEW_RECEIVABLES'), ('ADMIN', 'MANAGE_RECEIVABLES'), ('ADMIN', 'RECORD_PAYMENT'),
    ('ADMIN', 'CREDIT_AND_WRITE_OFF'), ('ADMIN', 'MANAGE_USERS'), ('ADMIN', 'MANAGE_API_CLIENTS'),
    ('OPERATOR', 'VIEW_RECEIVABLES'), ('OPERATOR', 'MANAGE_RECEIVABLES'), ('OPERATOR', 'RECORD_PAYMENT'),
    ('OPERATOR', 'CREDIT_AND_WRITE_OFF'),
    ('VIEWER', 'VIEW_RECEIVABLES'),
    ('DEVELOPER', 'API_CLIENT_CREDENTIALS')
) as m (role, permission) on m.role = u.role;

insert into app_user_permission (id_app_user, permission)
select id, 'RESOLVE_UNAPPLIED_CASH' from app_user where resolve_unapplied_cash;

-- "Has the credentials permission" and "has an API client" go together; the application keeps
-- that now, because a check constraint cannot read another table.
alter table app_user drop constraint chk_app_user_developer_client;
alter table app_user drop column role;
alter table app_user drop column resolve_unapplied_cash;
