-- Tabelas de controle de carga (execucoes, inventario de arquivos, checkpoints, metadados e rejeitados).

create table carga_execucao (
    id                   bigserial primary key,
    ano                  int            not null,
    turnos               varchar(40)    not null,
    camadas              varchar(200)   not null,
    ufs                  varchar(200),
    estado               varchar(30)    not null default 'INICIADA',
    arquivos_totais      int            not null default 0,
    arquivos_concluidos  int            not null default 0,
    iniciado_em          timestamptz    not null default now(),
    atualizado_em        timestamptz    not null default now()
);

create table carga_arquivo (
    id               bigserial primary key,
    resource_id      varchar(80)    not null unique,
    dataset          varchar(200)   not null,
    nome             varchar(400)   not null,
    url              varchar(1000)  not null,
    checksum_url     varchar(1000),
    camada           varchar(40)    not null,
    tipo             varchar(80)    not null,
    uf               varchar(2),
    turno            smallint,
    estado           varchar(20)    not null default 'DESCOBERTO',
    bytes            bigint,
    checksum_sha512  varchar(200),
    arquivo_local    varchar(1200),
    erro             text,
    ano              int           not null,
    descoberto_em    timestamptz   not null default now(),
    atualizado_em    timestamptz   not null default now()
);

create index idx_carga_arquivo_camada_estado on carga_arquivo (camada, estado);
create index idx_carga_arquivo_ano_uf on carga_arquivo (ano, uf);

create table carga_checkpoint (
    id            bigserial primary key,
    execucao_id   bigint references carga_execucao (id),
    arquivo_id    bigint not null references carga_arquivo (id),
    posicao       bigint not null default 0,
    contexto      jsonb,
    atualizado_em timestamptz not null default now()
);

create unique index uq_carga_checkpoint_arquivo on carga_checkpoint (arquivo_id);

create table carga_metadado (
    id            bigserial primary key,
    arquivo_id    bigint not null references carga_arquivo (id),
    tipo          varchar(60) not null,
    chave         varchar(300) not null,
    valor         jsonb not null,
    atualizado_em timestamptz not null default now()
);

create index idx_carga_metadado_arquivo on carga_metadado (arquivo_id, tipo);

create table carga_rejeitado (
    id            bigserial primary key,
    arquivo_id    bigint references carga_arquivo (id),
    camada        varchar(40),
    motivo        varchar(400) not null,
    detalhe       text,
    quantidade    bigint not null default 1,
    registrado_em timestamptz not null default now()
);

create index idx_carga_rejeitado_arquivo on carga_rejeitado (arquivo_id);
