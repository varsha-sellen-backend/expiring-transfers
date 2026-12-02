create table transfers (
    id               uuid primary key,
    share_token_hash varchar(64)  not null unique,
    owner_token_hash varchar(64)  not null,
    status           varchar(20)  not null,
    created_at       timestamptz  not null,
    expires_at       timestamptz  not null,
    download_limit   integer,
    download_count   integer      not null default 0,
    total_size_bytes bigint       not null,
    version          bigint       not null default 0,
    constraint ck_transfers_status check (status in ('PENDING_UPLOAD', 'ACTIVE', 'EXPIRED', 'PURGED')),
    constraint ck_transfers_download_limit check (download_limit is null or download_limit between 1 and 100)
);

-- Serves both scheduled jobs: "due for expiry" and "due for purge" scans.
create index ix_transfers_status_expires_at on transfers (status, expires_at);

create table transfer_files (
    id           uuid primary key,
    transfer_id  uuid         not null references transfers (id) on delete cascade,
    position     integer      not null,
    file_name    varchar(255) not null,
    size_bytes   bigint       not null,
    content_type varchar(127),
    storage_key  varchar(512) not null,
    uploaded     boolean      not null default false
);

create index ix_transfer_files_transfer_id on transfer_files (transfer_id);
