-- Eventos de log das urnas (pacotes transmitidos) e resumo pre-agregado por urna.

create table urna_log_evento (
    id           bigserial primary key,
    arquivo_id   bigint not null,
    uf           varchar(2),
    cd_municipio int,
    nr_zona      int,
    nr_secao     int,
    turno        smallint,
    urna_serial  varchar(80),
    tipo         varchar(160),
    ocorrido_em  timestamptz,
    detalhe      jsonb
);
create index idx_ule_arquivo on urna_log_evento (arquivo_id);
create index idx_ule_urna on urna_log_evento (uf, cd_municipio, nr_zona, nr_secao);
create index idx_ule_tipo on urna_log_evento (tipo);

create table urna_log_resumo (
    id               bigserial primary key,
    arquivo_id       bigint not null,
    uf               varchar(2),
    cd_municipio     int,
    nr_zona          int,
    nr_secao         int,
    turno            smallint,
    urna_serial       varchar(80),
    total_eventos     int not null default 0,
    total_erros       int not null default 0,
    ultimo_evento_em timestamptz,
    constraint uq_urna_log_resumo unique (uf, cd_municipio, nr_zona, nr_secao, turno, urna_serial)
);
create index idx_ulr_erros on urna_log_resumo (total_erros desc);
