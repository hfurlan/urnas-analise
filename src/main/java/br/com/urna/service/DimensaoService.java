package br.com.urna.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reconstrucao idempotente das dimensoes normalizadas a partir das brutas. */
@Service
public class DimensaoService {

    private final JdbcTemplate jdbc;

    public DimensaoService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void reconstruir(int ano) {
        jdbc.update("truncate table candidato, partido, municipio, zona, secao, aptos");

        jdbc.update("""
                insert into municipio (cd_municipio, uf, nm_municipio)
                select cd_municipio, uf, max(nm_municipio)
                from (
                    select cd_municipio, uf, nm_municipio from bruto_votacao_secao
                    union all
                    select cd_municipio, uf, nm_municipio from bruto_votacao_candidato_munzona
                    union all
                    select cd_municipio, uf, nm_municipio from bruto_detalhe_votacao_secao
                ) u
                where cd_municipio is not null and uf is not null
                group by cd_municipio, uf
                """);

        jdbc.update("""
                insert into zona (uf, cd_municipio, nr_zona)
                select distinct uf, cd_municipio, nr_zona
                from (
                    select uf, cd_municipio, nr_zona from bruto_votacao_secao
                    union all
                    select uf, cd_municipio, nr_zona from bruto_detalhe_votacao_secao
                ) u
                where uf is not null and cd_municipio is not null and nr_zona is not null
                """);

        jdbc.update("""
                insert into secao (uf, cd_municipio, nr_zona, nr_secao, qt_aptos)
                select distinct s.uf, s.cd_municipio, s.nr_zona, s.nr_secao,
                       (select max(d.qt_aptos) from bruto_detalhe_votacao_secao d
                         where d.uf = s.uf and d.cd_municipio = s.cd_municipio
                           and d.nr_zona = s.nr_zona and d.nr_secao = s.nr_secao)
                from (
                    select distinct uf, cd_municipio, nr_zona, nr_secao from bruto_votacao_secao
                    union
                    select distinct uf, cd_municipio, nr_zona, nr_secao from bruto_detalhe_votacao_secao
                ) s
                where uf is not null and cd_municipio is not null and nr_secao is not null
                """);

        jdbc.update("""
                insert into aptos (uf, cd_municipio, nr_zona, nr_secao, turno, qt_aptos)
                select distinct uf, cd_municipio, nr_zona, nr_secao, turno, qt_aptos
                from bruto_detalhe_votacao_secao
                where uf is not null and cd_municipio is not null and nr_secao is not null
                  and turno is not null and qt_aptos is not null
                """);

        jdbc.update("""
                insert into partido (nr_partido, sg_partido, nm_partido)
                select nr_partido, max(sg_partido), null
                from (
                    select nr_partido, sg_partido from bruto_votacao_secao
                    union all
                    select nr_partido, sg_partido from bruto_votacao_candidato_munzona
                    union all
                    select nr_partido, sg_partido from bruto_votacao_partido_munzona
                ) u
                where nr_partido is not null
                group by nr_partido
                """);

        jdbc.update("""
                insert into candidato (sq_candidato, nr_candidato, nm_candidato, cd_cargo, nr_partido, ano)
                select distinct sq_candidato, nr_candidato, nm_candidato, cd_cargo, nr_partido, ?
                from bruto_votacao_candidato_munzona
                where sq_candidato is not null
                """, ano);
    }
}
