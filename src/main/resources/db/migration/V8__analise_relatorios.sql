-- Achados das rotinas de analise e controle de relatorios gerados.

create table analise_achado (
    id             bigserial primary key,
    rotina         varchar(60)  not null,
    tipo           varchar(80)  not null,
    severidade     varchar(20)  not null default 'INFO',
    uf             varchar(2),
    cd_municipio   int,
    nm_municipio   varchar(300),
    nr_zona        int,
    nr_secao       int,
    turno          smallint,
    cd_cargo       int,
    candidato      varchar(300),
    valor_esperado numeric,
    valor_obtido   numeric,
    diferenca      numeric,
    detalhe        text,
    registrado_em  timestamptz not null default now()
);
create index idx_achado_rotina on analise_achado (rotina, tipo);
create index idx_achado_severidade on analise_achado (severidade);

create table relatorio (
    id          bigserial primary key,
    rotina      varchar(120) not null,
    escopo      varchar(200),
    caminho_json  varchar(1000),
    caminho_csv   varchar(1000),
    caminho_html  varchar(1000),
    gerado_em   timestamptz not null default now()
);
