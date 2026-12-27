-- Visoes materializadas de resumo (refresh via endpoint pos-carga).

create materialized view mv_resumo_cargo_uf as
select uf, turno, cd_cargo, nr_votavel, nm_votavel, sum(qt_votos) as qt_votos
from bruto_votacao_secao
group by uf, turno, cd_cargo, nr_votavel, nm_votavel;

create unique index uq_mv_resumo_cargo_uf on mv_resumo_cargo_uf (uf, turno, cd_cargo, nr_votavel);

create materialized view mv_resumo_candidato_munzona as
select uf, cd_municipio, nm_municipio, nr_zona, turno, cd_cargo,
       nr_candidato, nm_candidato, sum(qt_votos) as qt_votos
from bruto_votacao_candidato_munzona
group by uf, cd_municipio, nm_municipio, nr_zona, turno, cd_cargo, nr_candidato, nm_candidato;

create unique index uq_mv_resumo_candidato_mz on mv_resumo_candidato_munzona
    (uf, cd_municipio, nr_zona, turno, cd_cargo, nr_candidato);

create materialized view mv_resumo_comparecimento as
select uf, cd_municipio, nm_municipio, turno,
       sum(qt_aptos) as qt_aptos,
       sum(qt_comparecimento) as qt_comparecimento,
       sum(qt_abstencoes) as qt_abstencoes
from bruto_detalhe_votacao_secao
group by uf, cd_municipio, nm_municipio, turno;

create unique index uq_mv_resumo_comparecimento on mv_resumo_comparecimento
    (uf, cd_municipio, turno);

create materialized view mv_resumo_bu_cargo_uf as
select b.uf, b.turno, v.cd_cargo, v.nr_votavel, v.nm_votavel, sum(v.qt_votos) as qt_votos
from boletim_urna b
join bu_voto v on v.boletim_id = b.id
group by b.uf, b.turno, v.cd_cargo, v.nr_votavel, v.nm_votavel;

create unique index uq_mv_resumo_bu_cargo_uf on mv_resumo_bu_cargo_uf (uf, turno, cd_cargo, nr_votavel);

create materialized view mv_resumo_origem as
select coalesce(c.uf, b.uf) as uf,
       coalesce(c.turno, b.turno) as turno,
       coalesce(c.cd_cargo, b.cd_cargo) as cd_cargo,
       coalesce(c.nr_votavel, b.nr_votavel) as nr_votavel,
       coalesce(c.nm_votavel, b.nm_votavel) as nm_votavel,
       c.qt_votos as qt_votos_csv,
       b.qt_votos as qt_votos_bu,
       coalesce(c.qt_votos, 0) - coalesce(b.qt_votos, 0) as diferenca_csv_bu
from mv_resumo_cargo_uf c
full outer join mv_resumo_bu_cargo_uf b
      on b.uf = c.uf and b.turno = c.turno and b.cd_cargo = c.cd_cargo and b.nr_votavel = c.nr_votavel;

create unique index uq_mv_resumo_origem on mv_resumo_origem (uf, turno, cd_cargo, nr_votavel);
