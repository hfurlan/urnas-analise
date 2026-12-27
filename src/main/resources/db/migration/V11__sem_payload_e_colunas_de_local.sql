-- O payload jsonb repetia a linha inteira do CSV (cerca de 86% do espaco) sem
-- nenhum leitor nas tabelas de votacao. O que interessava vira coluna.

alter table bruto_votacao_secao
    drop column payload,
    add column sq_candidato varchar(30);

alter table bruto_detalhe_votacao_secao
    drop column payload,
    add column nr_local_votacao int,
    add column nm_local_votacao varchar(300),
    add column ds_local_votacao_endereco varchar(400);

alter table secao
    add column nr_local_votacao int,
    add column nm_local_votacao varchar(300),
    add column ds_local_votacao_endereco varchar(400);

alter table bruto_votacao_candidato_munzona drop column payload;
alter table bruto_votacao_partido_munzona drop column payload;
alter table bruto_detalhe_votacao_munzona drop column payload;

-- Do bweb: eleitores com biometria que nao foram habilitados por ela, e o
-- horario de funcionamento da urna (hora local, como publicado).

alter table boletim_urna
    add column qt_biometria_sem_habilitacao int,
    add column aberta_em timestamp,
    add column encerrada_em timestamp;

-- Verificar a chave estrangeira a cada voto mais que dobrava o tempo do COPY.
-- O vinculo e garantido pelo ingestor, que usa o id devolvido pelo boletim.

alter table bu_voto drop constraint bu_voto_boletim_id_fkey;

-- Gedai e totalizacao nao eram lidos por nenhuma rotina e saem da carga.

delete from carga_checkpoint where arquivo_id in (select id from carga_arquivo
    where tipo in ('gedai_log', 'relatorio_totalizacao', 'historico_totalizacao'));
delete from carga_metadado where arquivo_id in (select id from carga_arquivo
    where tipo in ('gedai_log', 'relatorio_totalizacao', 'historico_totalizacao'));
delete from carga_rejeitado where arquivo_id in (select id from carga_arquivo
    where tipo in ('gedai_log', 'relatorio_totalizacao', 'historico_totalizacao'));
delete from carga_arquivo
    where tipo in ('gedai_log', 'relatorio_totalizacao', 'historico_totalizacao');

drop table bruto_gedai_log;
drop table bruto_relatorio_totalizacao;
drop table bruto_historico_totalizacao;

-- Os nomes saem do agrupamento: um votavel com duas grafias gerava duas linhas
-- e violava o indice unico no refresh. O comparecimento passa a contar cada
-- secao uma vez (o detalhe traz uma linha por cargo).

drop materialized view mv_resumo_origem;
drop materialized view mv_resumo_bu_cargo_uf;
drop materialized view mv_resumo_cargo_uf;
drop materialized view mv_resumo_candidato_munzona;
drop materialized view mv_resumo_comparecimento;

create materialized view mv_resumo_cargo_uf as
select uf, turno, cd_cargo, nr_votavel, max(nm_votavel) as nm_votavel, sum(qt_votos) as qt_votos
from bruto_votacao_secao
group by uf, turno, cd_cargo, nr_votavel;

create unique index uq_mv_resumo_cargo_uf on mv_resumo_cargo_uf (uf, turno, cd_cargo, nr_votavel);

create materialized view mv_resumo_candidato_munzona as
select uf, cd_municipio, max(nm_municipio) as nm_municipio, nr_zona, turno, cd_cargo,
       nr_candidato, max(nm_candidato) as nm_candidato, sum(qt_votos) as qt_votos
from bruto_votacao_candidato_munzona
group by uf, cd_municipio, nr_zona, turno, cd_cargo, nr_candidato;

create unique index uq_mv_resumo_candidato_mz on mv_resumo_candidato_munzona
    (uf, cd_municipio, nr_zona, turno, cd_cargo, nr_candidato);

create materialized view mv_resumo_comparecimento as
select uf, cd_municipio, max(nm_municipio) as nm_municipio, turno,
       sum(qt_aptos) as qt_aptos,
       sum(qt_comparecimento) as qt_comparecimento,
       sum(qt_abstencoes) as qt_abstencoes
from (
    select uf, cd_municipio, max(nm_municipio) as nm_municipio, nr_zona, nr_secao, turno,
           max(qt_aptos) as qt_aptos,
           max(qt_comparecimento) as qt_comparecimento,
           max(qt_abstencoes) as qt_abstencoes
    from bruto_detalhe_votacao_secao
    group by uf, cd_municipio, nr_zona, nr_secao, turno
) s
group by uf, cd_municipio, turno;

create unique index uq_mv_resumo_comparecimento on mv_resumo_comparecimento (uf, cd_municipio, turno);

create materialized view mv_resumo_bu_cargo_uf as
select b.uf, b.turno, v.cd_cargo, v.nr_votavel, max(v.nm_votavel) as nm_votavel, sum(v.qt_votos) as qt_votos
from boletim_urna b
join bu_voto v on v.boletim_id = b.id
group by b.uf, b.turno, v.cd_cargo, v.nr_votavel;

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
