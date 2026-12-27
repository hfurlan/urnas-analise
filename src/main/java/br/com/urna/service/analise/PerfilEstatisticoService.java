package br.com.urna.service.analise;

import br.com.urna.repository.AnaliseRepository;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Rotina perfil-estatistico: participacao relativa por candidato em cada
 * municipio contra a participacao na UF, com ranking dos maiores desvios.
 */
@Service
public class PerfilEstatisticoService {

    private static final String ROTINA = "perfil-estatistico";

    private final JdbcTemplate jdbc;
    private final AnaliseRepository achados;

    public PerfilEstatisticoService(JdbcTemplate jdbc, AnaliseRepository achados) {
        this.jdbc = jdbc;
        this.achados = achados;
    }

    public int executar() {
        achados.limparRotina(ROTINA);
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                with por_uf as (
                    select uf, turno, cd_cargo, nr_candidato, nm_candidato,
                           sum(qt_votos) as votos_uf
                    from mv_resumo_candidato_munzona
                    group by uf, turno, cd_cargo, nr_candidato, nm_candidato
                ), total_uf as (
                    select uf, turno, cd_cargo, sum(votos_uf) as total
                    from por_uf group by uf, turno, cd_cargo
                ), por_mun as (
                    select uf, turno, cd_cargo, nr_candidato, nm_candidato,
                           cd_municipio, nm_municipio, sum(qt_votos) as votos_mun
                    from mv_resumo_candidato_munzona
                    group by uf, turno, cd_cargo, nr_candidato, nm_candidato, cd_municipio, nm_municipio
                ), total_mun as (
                    select uf, turno, cd_cargo, cd_municipio, sum(qt_votos) as total
                    from mv_resumo_candidato_munzona
                    group by uf, turno, cd_cargo, cd_municipio
                )
                select m.uf, m.turno, m.cd_cargo, m.nr_candidato, m.nm_candidato,
                       m.cd_municipio, m.nm_municipio,
                       m.votos_mun::double precision / nullif(t.total, 0) as participacao_mun,
                       p.votos_uf::double precision / nullif(u.total, 0) as participacao_uf,
                       abs(m.votos_mun::double precision / nullif(t.total, 0)
                           - p.votos_uf::double precision / nullif(u.total, 0)) as desvio
                from por_mun m
                join total_mun t on t.uf = m.uf and t.turno = m.turno and t.cd_cargo = m.cd_cargo
                        and t.cd_municipio = m.cd_municipio
                join por_uf p on p.uf = m.uf and p.turno = m.turno and p.cd_cargo = m.cd_cargo
                        and p.nr_candidato = m.nr_candidato
                join total_uf u on u.uf = p.uf and u.turno = p.turno and u.cd_cargo = p.cd_cargo
                order by desvio desc nulls last
                limit 200
                """);
        for (Map<String, Object> l : linhas) {
            achados.registrar(ROTINA, "ranking-desvio-participacao", "INFO",
                    texto(l.get("uf")), inteiro(l.get("cd_municipio")), texto(l.get("nm_municipio")),
                    null, null, inteiro(l.get("turno")), inteiro(l.get("cd_cargo")),
                    texto(l.get("nm_candidato")),
                    decimal(l.get("participacao_uf")), decimal(l.get("participacao_mun")),
                    decimal(l.get("desvio")), "nr_candidato=" + texto(l.get("nr_candidato")));
        }
        return linhas.size();
    }

    private static String texto(Object valor) {
        return valor == null ? null : valor.toString();
    }

    private static Integer inteiro(Object valor) {
        return valor == null ? null : ((Number) valor).intValue();
    }

    private static Double decimal(Object valor) {
        return valor == null ? null : ((Number) valor).doubleValue();
    }
}
