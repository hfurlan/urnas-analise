-- Boletim de Urna normalizado (origem: bweb CSV por UF/turno e BU JSON dos pacotes transmitidos).

create table boletim_urna (
    id                 bigserial primary key,
    arquivo_id         bigint not null,
    uf                 varchar(2) not null,
    cd_municipio       int not null,
    nm_municipio       varchar(300),
    nr_zona            int not null,
    nr_secao           int not null,
    turno              smallint not null,
    urna_serial        varchar(80),
    hash_bu            varchar(300),
    qt_aptos           int,
    qt_comparecimento  int,
    qt_brancos         int,
    qt_nulos           int,
    qt_anulados        int,
    unico              boolean not null default true,
    constraint uq_boletim_urna unique (uf, cd_municipio, nr_zona, nr_secao, turno)
);
create index idx_bu_arquivo on boletim_urna (arquivo_id);
create index idx_bu_chave on boletim_urna (uf, turno);

create table bu_voto (
    id           bigserial primary key,
    boletim_id   bigint not null references boletim_urna (id),
    arquivo_id   bigint not null,
    cd_cargo     int,
    nr_votavel   varchar(20),
    nm_votavel   varchar(400),
    nr_partido   varchar(10),
    qt_votos     int
);
create index idx_bu_voto_boletim on bu_voto (boletim_id);
create index idx_bu_voto_cargo on bu_voto (cd_cargo, nr_votavel);
create index idx_bu_voto_arquivo on bu_voto (arquivo_id);
