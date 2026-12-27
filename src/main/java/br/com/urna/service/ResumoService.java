package br.com.urna.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Refresh das visoes materializadas e consulta de resumos por dimensao. */
@Service
public class ResumoService {

    private final JdbcTemplate jdbc;

    public ResumoService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void atualizar() {
        for (String visao : List.of("mv_resumo_cargo_uf", "mv_resumo_candidato_munzona",
                "mv_resumo_comparecimento", "mv_resumo_bu_cargo_uf", "mv_resumo_origem")) {
            jdbc.update("refresh materialized view " + visao);
        }
    }

    public List<Map<String, Object>> consultar(String dimensao, String uf, Integer turno,
                                                Integer cargo, Integer limite, Integer deslocamento) {
        int limiteFinal = limite == null ? 200 : limite;
        int deslocamentoFinal = deslocamento == null ? 0 : deslocamento;
        String visao = switch (dimensao) {
            case "cargo-uf", "cargo_uf" -> """
                    select uf, turno, cd_cargo, nr_votavel, nm_votavel, qt_votos
                    from mv_resumo_cargo_uf""";
            case "candidato-munzona", "candidato_munzona" -> """
                    select uf, cd_municipio, nm_municipio, nr_zona, turno, cd_cargo, nr_candidato,
                           nm_candidato, qt_votos
                    from mv_resumo_candidato_munzona""";
            case "comparecimento" -> """
                    select uf, cd_municipio, nm_municipio, turno, qt_aptos, qt_comparecimento, qt_abstencoes
                    from mv_resumo_comparecimento""";
            case "origem" -> """
                    select uf, turno, cd_cargo, nr_votavel, nm_votavel, qt_votos_csv, qt_votos_bu,
                           diferenca_csv_bu
                    from mv_resumo_origem""";
            case "inventario" -> """
                    select camada, estado, count(*) as arquivos, coalesce(sum(bytes), 0) as bytes
                    from carga_arquivo group by camada, estado order by camada, estado""";
            default -> null;
        };
        if (visao == null) {
            throw new IllegalArgumentException("dimensao de resumo desconhecida: " + dimensao);
        }
        List<String> filtros = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (visao.contains("mv_resumo_")) {
            if (uf != null) {
                filtros.add("uf = ?");
                args.add(uf);
            }
            if (turno != null) {
                filtros.add("turno = ?");
                args.add(turno);
            }
            if (cargo != null && !visao.contains("comparecimento")) {
                filtros.add("cd_cargo = ?");
                args.add(cargo);
            }
        }
        String sql = visao;
        if (!filtros.isEmpty()) {
            sql += " where " + String.join(" and ", filtros);
        }
        sql += " limit " + limiteFinal + " offset " + deslocamentoFinal;
        return jdbc.queryForList(sql, args.toArray());
    }

    public Map<String, Object> cobertura() {
        Map<String, Object> saida = new HashMap<>();
        saida.put("camadas", jdbc.queryForList("""
                select camada, estado, count(*) as arquivos from carga_arquivo
                group by camada, estado order by camada, estado
                """));
        saida.put("boletins", jdbc.queryForObject("select count(*) from boletim_urna", Long.class));
        saida.put("votos_bu", jdbc.queryForObject("select count(*) from bu_voto", Long.class));
        saida.put("linhas_votacao_secao",
                jdbc.queryForObject("select count(*) from bruto_votacao_secao", Long.class));
        return saida;
    }
}
