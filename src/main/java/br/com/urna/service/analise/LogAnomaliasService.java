package br.com.urna.service.analise;

import br.com.urna.repository.AnaliseRepository;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Rotina logs-correspondencias: secoes em que a urna usada nao foi a prevista ou
 * o voto nao saiu dela pelo caminho normal, e logs que nao fecham com o boletim.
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
        return correspondencias() + logsDiferentesDoBoletim();
    }

    /**
     * Correspondencia efetivada: TP_DIVERGENCIA 'C' = carga da urna diferente da
     * esperada; CD_ORIGEM_VOTO 'U' = urna da secao (as demais sao sistema de
     * apuracao ou boletim recuperado). A retificacao substitui o original.
     */
    private int correspondencias() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                with efetivada as (
                    select distinct on (a.turno, c.payload->>'CD_MUNICIPIO', c.payload->>'NR_ZONA',
                                        c.payload->>'NR_SECAO')
                           c.uf, a.turno, (c.payload->>'CD_MUNICIPIO')::integer as cd_municipio,
                           c.payload->>'NM_MUNICIPIO' as nm_municipio,
                           (c.payload->>'NR_ZONA')::integer as nr_zona,
                           (c.payload->>'NR_SECAO')::integer as nr_secao,
                           c.payload->>'TP_DIVERGENCIA' as divergencia,
                           c.payload->>'CD_ORIGEM_VOTO' as origem,
                           c.payload->>'DS_ORIGEM_VOTO' as ds_origem,
                           c.payload->>'NR_URNA_ESPERADA' as esperada,
                           c.payload->>'NR_URNA_EFETIVADA' as efetivada
                    from bruto_correspondencia c join carga_arquivo a on a.id = c.arquivo_id
                    where c.payload->>'CD_ORIGEM_VOTO' is not null
                    order by a.turno, c.payload->>'CD_MUNICIPIO', c.payload->>'NR_ZONA',
                             c.payload->>'NR_SECAO', (a.nome ilike '%retifica%') desc, c.id desc
                )
                select * from efetivada where divergencia = 'C' or origem <> 'U'
                """);
        for (Map<String, Object> l : linhas) {
            boolean daUrna = "U".equals(l.get("origem"));
            registrar(daUrna ? "urna-diferente-da-esperada" : "voto-fora-do-fluxo-normal",
                    daUrna ? "INFO" : "MEDIA", l, null, null,
                    "origem=" + l.get("ds_origem") + " esperada=" + l.get("esperada")
                            + " efetivada=" + l.get("efetivada"));
        }
        return linhas.size();
    }

    private int logsDiferentesDoBoletim() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select b.uf, b.cd_municipio, b.nm_municipio, b.nr_zona, b.nr_secao, b.turno,
                       b.qt_comparecimento, l.qt_votos, l.qt_logs_anteriores
                from urna_log l
                join boletim_urna b on b.uf = l.uf and b.cd_municipio = l.cd_municipio
                     and b.nr_zona = l.nr_zona and b.nr_secao = l.nr_secao and b.turno = l.turno
                where l.qt_votos <> b.qt_comparecimento
                """);
        for (Map<String, Object> l : linhas) {
            registrar("log-difere-do-boletim", "ALTA", l, decimal(l.get("qt_comparecimento")),
                    decimal(l.get("qt_votos")), "logs_anteriores=" + l.get("qt_logs_anteriores"));
        }
        return linhas.size();
    }

    private void registrar(String tipo, String severidade, Map<String, Object> l,
                           Double esperado, Double obtido, String detalhe) {
        achados.registrar(ROTINA, tipo, severidade, (String) l.get("uf"), inteiro(l.get("cd_municipio")),
                (String) l.get("nm_municipio"), inteiro(l.get("nr_zona")), inteiro(l.get("nr_secao")),
                inteiro(l.get("turno")), null, null, esperado, obtido,
                esperado == null || obtido == null ? null : obtido - esperado, detalhe);
    }

    private static Integer inteiro(Object valor) {
        return valor == null ? null : ((Number) valor).intValue();
    }

    private static Double decimal(Object valor) {
        return valor == null ? null : ((Number) valor).doubleValue();
    }
}
