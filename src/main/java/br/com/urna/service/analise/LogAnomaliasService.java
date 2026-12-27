package br.com.urna.service.analise;

import br.com.urna.repository.AnaliseRepository;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Rotina logs-correspondencias: urnas com erros/eventos anormais e
 * correspondencias esperadas nao efetivadas (cenario de urna de contingencia).
 */
@Service
public class LogAnomaliasService {

    private static final String ROTINA = "logs-correspondencias";

    private final JdbcTemplate jdbc;
    private final AnaliseRepository achados;

    public LogAnomaliasService(JdbcTemplate jdbc, AnaliseRepository achados) {
        this.jdbc = jdbc;
        this.achados = achados;
    }

    public int executar() {
        achados.limparRotina(ROTINA);
        int total = 0;
        total += urnasComErros();
        total += eventosAgrupados();
        total += correspondenciasNaoEfetivadas();
        total += rdvIntervalosSuspeitos();
        return total;
    }

    private int urnasComErros() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select uf, cd_municipio, nr_zona, nr_secao, turno, total_erros, total_eventos
                from urna_log_resumo
                where total_erros > 0
                order by total_erros desc limit 5000
                """);
        for (Map<String, Object> l : linhas) {
            achados.registrar(ROTINA, "urna-com-erros", "ALTA", texto(l.get("uf")),
                    inteiro(l.get("cd_municipio")), null, inteiro(l.get("nr_zona")),
                    inteiro(l.get("nr_secao")), inteiro(l.get("turno")), null, null,
                    null, decimal(l.get("total_erros")), decimal(l.get("total_erros")),
                    "total_eventos=" + texto(l.get("total_eventos")));
        }
        return linhas.size();
    }

    private int eventosAgrupados() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select uf, tipo, count(*) as eventos
                from urna_log_evento
                where lower(tipo) like '%erro%' or lower(tipo) like '%falha%'
                   or lower(tipo) like '%anomal%'
                group by uf, tipo order by eventos desc limit 500
                """);
        for (Map<String, Object> l : linhas) {
            achados.registrar(ROTINA, "evento-anomalo", "MEDIA", texto(l.get("uf")),
                    null, null, null, null, null, null, texto(l.get("tipo")),
                    null, decimal(l.get("eventos")), decimal(l.get("eventos")), null);
        }
        return linhas.size();
    }

    private int correspondenciasNaoEfetivadas() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select uf, turno,
                       count(*) filter (where payload::text ilike '%nao efetivad%') as nao_efetivadas,
                       count(*) as total
                from bruto_correspondencia
                group by uf, turno having count(*) filter (where payload::text ilike '%nao efetivad%') > 0
                """);
        for (Map<String, Object> l : linhas) {
            achados.registrar(ROTINA, "correspondencia-nao-efetivada", "MEDIA",
                    texto(l.get("uf")), null, null, null, null, inteiro(l.get("turno")), null, null,
                    null, decimal(l.get("nao_efetivadas")), decimal(l.get("nao_efetivadas")),
                    "total_correspondencias=" + texto(l.get("total")));
        }
        return linhas.size();
    }

    private int rdvIntervalosSuspeitos() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select uf, cd_municipio, nr_zona, nr_secao, turno, cd_cargo,
                       duracao_segundos, total_votos
                from rdv_metrica_urna
                where duracao_segundos is not null and total_votos is not null and total_votos > 0
                  and (duracao_segundos::double precision / total_votos) < 1.0
                limit 5000
                """);
        for (Map<String, Object> l : linhas) {
            achados.registrar(ROTINA, "rdv-intervalo-suspeito", "MEDIA", texto(l.get("uf")),
                    inteiro(l.get("cd_municipio")), null, inteiro(l.get("nr_zona")),
                    inteiro(l.get("nr_secao")), inteiro(l.get("turno")), inteiro(l.get("cd_cargo")),
                    null, null, decimal(l.get("total_votos")), decimal(l.get("duracao_segundos")), null);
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
