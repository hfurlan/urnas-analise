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
                select * from (
                    select uf, turno, cd_cargo, nr_votavel, nm_votavel,
                           qt_votos_csv, qt_votos_bu, diferenca_csv_bu,
                           bool_or(qt_votos_csv is not null)
                               over (partition by uf, turno, cd_cargo) as cargo_no_csv
                    from mv_resumo_origem
                ) o
                where diferenca_csv_bu <> 0
                """);
        for (Map<String, Object> d : divergencias) {
            // eleicao local realizada junto (ex.: conselho distrital), que o TSE nao inclui no CSV
            boolean cargoNoCsv = Boolean.TRUE.equals(d.get("cargo_no_csv"));
            achados.registrar(ROTINA, cargoNoCsv ? "divergencia-csv-bu" : "cargo-so-no-boletim",
                    cargoNoCsv ? "ALTA" : "INFO",
                    texto(d.get("uf")), null, null, null, null,
                    inteiro(d.get("turno")), inteiro(d.get("cd_cargo")),
                    texto(d.get("nm_votavel")),
                    decimal(d.get("qt_votos_csv")), decimal(d.get("qt_votos_bu")),
                    decimal(d.get("diferenca_csv_bu")),
                    "votavel=" + texto(d.get("nr_votavel")));
        }
        return divergencias.size();
    }

    /**
     * O arquivo por municipio/zona so tem candidatos: brancos (95), nulos (96) e
     * votos de legenda (numero de 2 digitos para deputado) ficam de fora. Quem
     * deixou de ser candidato tambem nao aparece nele: o TSE conta esses votos
     * como nulos tecnicos.
     */
    private int compararSecaoMunzona() {
        List<Map<String, Object>> divergencias = jdbc.queryForList("""
                with secao as (
                    select uf, turno, cd_cargo, nr_votavel as nr_candidato, sum(qt_votos) as votos
                    from bruto_votacao_secao
                    where nr_votavel not in ('95', '96')
                      and not (cd_cargo in (6, 7, 8) and length(nr_votavel) = 2)
                    group by uf, turno, cd_cargo, nr_votavel
                ), munzona as (
                    select uf, turno, cd_cargo, nr_candidato, sum(qt_votos) as votos
                    from bruto_votacao_candidato_munzona group by uf, turno, cd_cargo, nr_candidato
                )
                select * from (
                    select uf, turno, cd_cargo, nr_candidato,
                           s.votos as votos_secao, m.votos as votos_munzona,
                           bool_or(m.votos is not null) over (partition by uf, turno, cd_cargo) as cargo_no_munzona
                    from secao s
                    full outer join munzona m using (uf, turno, cd_cargo, nr_candidato)
                ) c
                where coalesce(votos_secao, 0) <> coalesce(votos_munzona, 0)
                """);
        for (Map<String, Object> d : divergencias) {
            Double secao = decimal(d.get("votos_secao"));
            Double munzona = decimal(d.get("votos_munzona"));
            boolean semCandidato = munzona == null && Boolean.TRUE.equals(d.get("cargo_no_munzona"));
            achados.registrar(ROTINA, semCandidato ? "votos-sem-candidato-valido" : "divergencia-secao-munzona",
                    semCandidato ? "INFO" : "MEDIA",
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
