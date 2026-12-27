-- Metricas agregadas por urna/cargo extraidas dos RDV/VOTA (bruto nao retido por padrao).

create table rdv_metrica_urna (
    id                    bigserial primary key,
    arquivo_id            bigint not null,
    uf                    varchar(2),
    cd_municipio          int,
    nr_zona               int,
    nr_secao              int,
    turno                 smallint,
    urna_serial           varchar(80),
    cd_cargo              int,
    total_votos           int,
    primeiro_voto_em      timestamptz,
    ultimo_voto_em        timestamptz,
    duracao_segundos      int,
    histograma_intervalos jsonb,
    votos_por_minuto      jsonb,
    constraint uq_rdv_metrica unique (uf, cd_municipio, nr_zona, nr_secao, turno, urna_serial, cd_cargo)
);
create index idx_rdv_arquivo on rdv_metrica_urna (arquivo_id);
