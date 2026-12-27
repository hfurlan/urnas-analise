package br.com.urna.service.analise;

import br.com.urna.repository.AnaliseRepository;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Rotina conferencia-totais: compara por cargo/turno/UF/votavel a soma dos BUs
 * com os CSVs de votacao por secao e com a votacao por candidato em municipio/zona.
 */
@Service
public class ConferenciaTotaisService {

    private static final String ROTINA = "conferencia-totais";

    private final JdbcTemplate jdbc;
    private final AnaliseRepository achados;

    public ConferenciaTotaisService(JdbcTemplate jdbc, AnaliseRepository achados) {
        this.jdbc = jdbc;
        this.achados = achados;
    }

    public int executar() {
        achados.limparRotina(ROTINA);
        int total = 0;
        total += compararOrigemCsvBu();
        total += compararSecaoMunzona();
        return total;
    }

    private int compararOrigemCsvBu() {
        List<Map<String, Object>> divergencias = jdbc.queryForList("""
                select uf, turno, cd_cargo, nr_votavel, nm_votavel,
                       qt_votos_csv, qt_votos_bu, diferenca_csv_bu
                from mv_resumo_origem
                where coalesce(diferenca_csv_bu, 1) <> 0
                   or qt_votos_csv is null or qt_votos_bu is null
                """);
        for (Map<String, Object> d : divergencias) {
            achados.registrar(ROTINA, "divergencia-csv-bu", "ALTA",
                    texto(d.get("uf")), inteiro(d.get("turno")), null, null, null,
                    inteiro(d.get("turno")), inteiro(d.get("cd_cargo")),
                    texto(d.get("nm_votavel")),
                    decimal(d.get("qt_votos_csv")), decimal(d.get("qt_votos_bu")),
                    decimal(d.get("diferenca_csv_bu")),
                    "votavel=" + texto(d.get("nr_votavel")));
        }
        return divergencias.size();
    }

    private int compararSecaoMunzona() {
        List<Map<String, Object>> divergencias = jdbc.queryForList("""
                with secao as (
                    select uf, turno, cd_cargo, nr_votavel as nr_candidato, sum(qt_votos) as votos
                    from bruto_votacao_secao group by uf, turno, cd_cargo, nr_votavel
                ), munzona as (
                    select uf, turno, cd_cargo, nr_candidato, sum(qt_votos) as votos
                    from bruto_votacao_candidato_munzona group by uf, turno, cd_cargo, nr_candidato
                )
                select coalesce(s.uf, m.uf) as uf, coalesce(s.turno, m.turno) as turno,
                       coalesce(s.cd_cargo, m.cd_cargo) as cd_cargo,
                       coalesce(s.nr_candidato, m.nr_candidato) as nr_candidato,
                       s.votos as votos_secao, m.votos as votos_munzona
                from secao s
                full outer join munzona m
                      on m.uf = s.uf and m.turno = s.turno and m.cd_cargo = s.cd_cargo
                     and m.nr_candidato = s.nr_candidato
                where coalesce(s.votos, -1) <> coalesce(m.votos, -1)
                """);
        for (Map<String, Object> d : divergencias) {
            Double secao = decimal(d.get("votos_secao"));
            Double munzona = decimal(d.get("votos_munzona"));
            achados.registrar(ROTINA, "divergencia-secao-munzona", "MEDIA",
                    texto(d.get("uf")), null, null, null, null,
                    inteiro(d.get("turno")), inteiro(d.get("cd_cargo")),
                    texto(d.get("nr_candidato")), secao, munzona,
                    secao == null || munzona == null ? null : secao - munzona, null);
        }
        return divergencias.size();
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
