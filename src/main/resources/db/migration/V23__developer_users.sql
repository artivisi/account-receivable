-- A DEVELOPER is a person who maintains one upstream application. The account is bound to that
-- application's API client and reaches nothing else: it sees the client's id and replaces its
-- secret. Every other role has no client.
alter table app_user add column id_api_client varchar(36) references api_client (id);
alter table app_user add constraint chk_app_user_developer_client
    check ((role = 'DEVELOPER') = (id_api_client is not null));
create index idx_app_user_api_client on app_user (id_api_client) where id_api_client is not null;
