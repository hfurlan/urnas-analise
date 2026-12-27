-- Tabelas brutas de ingestao dos CSVs do Repositorio de Dados Eleitorais.
-- Cada linha guarda arquivo_id (idempotencia por arquivo) + payload jsonb com o
-- registro completo original (cabecalho detectado dinamicamente).

create table bruto_votacao_secao (
    id            bigserial primary key,
    arquivo_id    bigint not null,
    uf            varchar(2),
    cd_municipio  int,
    nm_municipio  varchar(300),
    nr_zona       int,
    nr_secao      int,
    turno         smallint,
    cd_cargo      int,
    nr_votavel    varchar(20),
    nm_votavel    varchar(400),
    nr_partido    varchar(10),
    sg_partido    varchar(30),
    qt_votos      int,
    payload       jsonb
);
create index idx_bvs_chave on bruto_votacao_secao (uf, cd_municipio, nr_zona, nr_secao, turno, cd_cargo);
create index idx_bvs_arquivo on bruto_votacao_secao (arquivo_id);

create table bruto_votacao_candidato_munzona (
    id             bigserial primary key,
    arquivo_id     bigint not null,
    uf             varchar(2),
    cd_municipio   int,
    nm_municipio   varchar(300),
    nr_zona        int,
    turno          smallint,
    cd_cargo       int,
    sq_candidato   varchar(30),
    nr_candidato   varchar(20),
    nm_candidato   varchar(300),
    nr_partido     varchar(10),
    sg_partido     varchar(30),
    qt_votos       int,
    payload        jsonb
);
create index idx_bvcm_arquivo on bruto_votacao_candidato_munzona (arquivo_id);
create index idx_bvcm_chave on bruto_votacao_candidato_munzona (uf, cd_cargo, nr_candidato);

create table bruto_votacao_partido_munzona (
    id            bigserial primary key,
    arquivo_id    bigint not null,
    uf            varchar(2),
    cd_municipio  int,
    nm_municipio  varchar(300),
    nr_zona       int,
    turno         smallint,
    nr_partido    varchar(10),
    sg_partido    varchar(30),
    qt_votos      int,
    payload       jsonb
);
create index idx_bvpm_arquivo on bruto_votacao_partido_munzona (arquivo_id);

create table bruto_detalhe_votacao_munzona (
    id                bigserial primary key,
    arquivo_id        bigint not null,
    uf                varchar(2),
    cd_municipio      int,
    nm_municipio      varchar(300),
    nr_zona           int,
    turno             smallint,
    cd_cargo          int,
    qt_aptos          int,
    qt_comparecimento int,
    qt_abstencoes     int,
    qt_brancos        int,
    qt_nulos          int,
    qt_anulados       int,
    payload           jsonb
);
create index idx_bdvm_arquivo on bruto_detalhe_votacao_munzona (arquivo_id);

create table bruto_detalhe_votacao_secao (
    id                bigserial primary key,
    arquivo_id        bigint not null,
    uf                varchar(2),
    cd_municipio      int,
    nm_municipio      varchar(300),
    nr_zona           int,
    nr_secao          int,
    turno             smallint,
    cd_cargo          int,
    qt_aptos          int,
    qt_comparecimento int,
    qt_abstencoes     int,
    qt_brancos        int,
    qt_nulos          int,
    qt_anulados       int,
    payload           jsonb
);
create index idx_bdvs_chave on bruto_detalhe_votacao_secao (uf, cd_municipio, nr_zona, nr_secao, turno);
create index idx_bdvs_arquivo on bruto_detalhe_votacao_secao (arquivo_id);

create table bruto_relatorio_totalizacao (
    id          bigserial primary key,
    arquivo_id  bigint not null,
    uf          varchar(2),
    turno       smallint,
    payload     jsonb
);
create index idx_brt_arquivo on bruto_relatorio_totalizacao (arquivo_id);

create table bruto_historico_totalizacao (
    id          bigserial primary key,
    arquivo_id  bigint not null,
    turno       smallint,
    payload     jsonb
);
create index idx_bht_arquivo on bruto_historico_totalizacao (arquivo_id);

create table bruto_gedai_log (
    id          bigserial primary key,
    arquivo_id  bigint not null,
    uf          varchar(2),
    payload     jsonb
);
create index idx_bgl_arquivo on bruto_gedai_log (arquivo_id);

create table bruto_correspondencia (
    id          bigserial primary key,
    arquivo_id  bigint not null,
    uf          varchar(2),
    turno       smallint,
    payload     jsonb
);
create index idx_bc_arquivo on bruto_correspondencia (arquivo_id);
