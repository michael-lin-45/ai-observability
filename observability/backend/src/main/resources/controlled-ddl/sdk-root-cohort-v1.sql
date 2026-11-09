-- Explicit isolated Fresh H2 only. This script is not part of application schema initialization.
create table obs_sdk_root_source_coverage (
  system_key varchar(64) primary key,
  agent_id varchar(64) not null,
  source_owner varchar(64) not null,
  epoch_id varchar(64) not null,
  covered_from bigint not null,
  covered_through bigint not null,
  expires_at bigint not null,
  roster_sha char(64) not null,
  root_count int not null,
  conflict boolean not null
);
create table obs_sdk_root_lifecycle_fact (
  system_key varchar(64) not null,
  task_id varchar(256) not null,
  born_at bigint not null,
  terminal_at bigint,
  outcome varchar(16),
  terminal_sha char(64),
  conflict boolean not null,
  primary key (system_key, task_id),
  foreign key (system_key) references obs_sdk_root_source_coverage(system_key)
);
