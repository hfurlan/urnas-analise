-- Dimensoes normalizadas derivadas das tabelas brutas (reconstruidas a cada carga).

create table partido (
    id          bigserial primary key,
    nr_partido  varchar(10) not null unique,
    sg_partido  varchar(30),
    nm_partido  varchar(300)
);

create table candidato (
    id           bigserial primary key,
    sq_candidato varchar(30) unique,
    nr_candidato varchar(20),
    nm_candidato varchar(300),
    cd_cargo     int,
    nr_partido   varchar(10),
    ano          int
);
create index idx_candidato_chave on candidato (cd_cargo, nr_candidato);

create table municipio (
    id           bigserial primary key,
    cd_municipio int not null,
    uf           varchar(2) not null,
    nm_municipio varchar(300),
    unique (cd_municipio, uf)
);

create table zona (
    id           bigserial primary key,
    uf           varchar(2) not null,
    cd_municipio int not null,
    nr_zona      int not null,
    unique (uf, cd_municipio, nr_zona)
);

create table secao (
    id           bigserial primary key,
    uf           varchar(2) not null,
    cd_municipio int not null,
    nr_zona      int not null,
    nr_secao     int not null,
    qt_aptos     int,
    unique (uf, cd_municipio, nr_zona, nr_secao)
);

create table aptos (
    id           bigserial primary key,
    uf           varchar(2) not null,
    cd_municipio int not null,
    nr_zona      int not null,
    nr_secao     int not null,
    turno        smallint not null,
    qt_aptos     int not null,
    unique (uf, cd_municipio, nr_zona, nr_secao, turno)
);

create or replace view vw_resultado_cargo_uf as
select uf, turno, cd_cargo, nr_votavel, nm_votavel, sum(qt_votos) as qt_votos
from bruto_votacao_secao
group by uf, turno, cd_cargo, nr_votavel, nm_votavel;

create or replace view vw_votacao_candidato_munzona as
select b.uf, b.cd_municipio, b.nm_municipio, b.nr_zona, b.turno, b.cd_cargo,
       b.nr_candidato, b.nm_candidato, b.nr_partido, b.sg_partido, sum(b.qt_votos) as qt_votos
from bruto_votacao_candidato_munzona b
group by b.uf, b.cd_municipio, b.nm_municipio, b.nr_zona, b.turno, b.cd_cargo,
         b.nr_candidato, b.nm_candidato, b.nr_partido, b.sg_partido;
