package br.com.urna.service.analise;

import br.com.urna.repository.AnaliseRepository;
import java.util.Comparator;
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
    private static final int MAXIMO = 200;

    private final JdbcTemplate jdbc;
    private final AnaliseRepository achados;

    public PerfilEstatisticoService(JdbcTemplate jdbc, AnaliseRepository achados) {
        this.jdbc = jdbc;
        this.achados = achados;
    }

    public int executar() {
        achados.limparRotina(ROTINA);
        // uma UF por vez: no pais inteiro o Postgres subestima os grupos e a consulta leva 45 minutos
        List<Map<String, Object>> linhas = jdbc.queryForList(
                        "select distinct uf from mv_resumo_cargo_uf where uf is not null", String.class).stream()
                .flatMap(uf -> maioresDesvios(uf).stream())
                .sorted(Comparator.comparing((Map<String, Object> l) -> decimal(l.get("desvio"))).reversed())
                .limit(MAXIMO)
                .toList();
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

    private List<Map<String, Object>> maioresDesvios(String uf) {
        return jdbc.queryForList("""
                with por_mun as (
                    select uf, turno, cd_cargo, nr_candidato, max(nm_candidato) as nm_candidato,
                           cd_municipio, max(nm_municipio) as nm_municipio, sum(qt_votos) as votos
                    from mv_resumo_candidato_munzona
                    where uf = ?
                    group by uf, turno, cd_cargo, nr_candidato, cd_municipio
                ), participacao as (
                    select p.*,
                           votos::double precision / nullif(sum(votos)
                               over (partition by turno, cd_cargo, cd_municipio), 0) as participacao_mun,
                           (sum(votos) over (partition by turno, cd_cargo, nr_candidato))::double precision
                               / nullif(sum(votos) over (partition by turno, cd_cargo), 0) as participacao_uf
                    from por_mun p
                )
                select *, abs(participacao_mun - participacao_uf) as desvio
                from participacao
                where participacao_mun is not null and participacao_uf is not null
                order by desvio desc
                limit ?
                """, uf, MAXIMO);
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
