package br.com.urna.service;

import br.com.urna.config.AppProperties;
import br.com.urna.repository.AnaliseRepository;
import br.com.urna.service.analise.ConferenciaTotaisService;
import br.com.urna.service.analise.LogAnomaliasService;
import br.com.urna.service.analise.PerfilEstatisticoService;
import br.com.urna.service.analise.SanidadeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Geracao dos relatorios consolidados em JSON, CSV e HTML navegavel. */
@Service
public class RelatorioService {

    private final ResumoService resumo;
    private final AnaliseRepository achados;
    private final ConferenciaTotaisService conferencia;
    private final SanidadeService sanidade;
    private final LogAnomaliasService logs;
    private final PerfilEstatisticoService perfil;
    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    public RelatorioService(ResumoService resumo, AnaliseRepository achados,
                            ConferenciaTotaisService conferencia, SanidadeService sanidade,
                            LogAnomaliasService logs, PerfilEstatisticoService perfil,
                            JdbcTemplate jdbc, AppProperties props) {
        this.resumo = resumo;
        this.achados = achados;
        this.conferencia = conferencia;
        this.sanidade = sanidade;
        this.logs = logs;
        this.perfil = perfil;
        this.jdbc = jdbc;
        this.props = props;
    }

    public long gerar(String escopo) {
        resumo.atualizar();
        Map<String, Integer> execucoes = new LinkedHashMap<>();
        execucoes.put("conferencia-totais", conferencia.executar());
        execucoes.put("sanidade", sanidade.executar());
        execucoes.put("logs-correspondencias", logs.executar());
        execucoes.put("perfil-estatistico", perfil.executar());

        Map<String, Object> dados = new LinkedHashMap<>();
        dados.put("escopo", escopo);
        dados.put("rotinas", execucoes);
        dados.put("cobertura", resumo.cobertura());
        dados.put("resumoAchados", achados.resumoAchados());
        dados.put("achados", achados.listarAchados(null, null, 1000));

        try {
            Path dir = Files.createDirectories(Path.of(props.reportsDir()));
            jdbc.update("insert into relatorio (rotina, escopo) values (?, ?)",
                    "consolidado", escopo == null ? "completo" : escopo);
            Long id = jdbc.queryForObject("select max(id) from relatorio", Long.class);
            long relatorioId = id == null ? 1L : id;
            Path pasta = dir.resolve(String.valueOf(relatorioId));
            Files.createDirectories(pasta);

            Path json = pasta.resolve("relatorio.json");
            Files.writeString(json, mapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(dados), StandardCharsets.UTF_8);

            Path csv = pasta.resolve("achados.csv");
            Files.writeString(csv, csvAchados(achados.listarAchados(null, null, 100_000)),
                    StandardCharsets.UTF_8);

            Path html = pasta.resolve("index.html");
            Files.writeString(html, htmlAchados(dados), StandardCharsets.UTF_8);

            jdbc.update("""
                    update relatorio set caminho_json = ?, caminho_csv = ?, caminho_html = ?
                    where id = ?
                    """, json.toString(), csv.toString(), html.toString(), relatorioId);
            return relatorioId;
        } catch (IOException e) {
            throw new IllegalStateException("falha ao gravar relatorio", e);
        }
    }

    public List<Map<String, Object>> listar() {
        return jdbc.queryForList("select id, rotina, escopo, gerado_em from relatorio order by id desc");
    }

    private static String csvAchados(List<Map<String, Object>> linhas) {
        if (linhas == null || linhas.isEmpty()) {
            return "rotina,tipo,severidade,uf,municipio,zona,secao,turno,cargo,candidato,"
                    + "valor_esperado,valor_obtido,diferenca\n";
        }
        List<String> colunas = new ArrayList<>(linhas.getFirst().keySet());
        StringBuilder sb = new StringBuilder(String.join(",", colunas)).append('\n');
        for (Map<String, Object> linha : linhas) {
            List<String> valores = new ArrayList<>();
            for (String coluna : colunas) {
                String valor = linha.get(coluna) == null ? "" : String.valueOf(linha.get(coluna));
                valores.add(valor.contains(",") || valor.contains("\"") || valor.contains("\n")
                        ? '"' + valor.replace("\"", "\"\"") + '"' : valor);
            }
            sb.append(String.join(",", valores)).append('\n');
        }
        return sb.toString();
    }

    private String htmlAchados(Map<String, Object> dados) {
        StringBuilder sb = new StringBuilder("""
                <!doctype html><html lang="pt-BR"><head><meta charset="utf-8">
                <title>Relatorio de analise das urnas</title>
                <style>
                body{font-family:sans-serif;margin:2rem;color:#222}
                table{border-collapse:collapse;width:100%;margin:1rem 0 2rem}
                th,td{border:1px solid #bbb;padding:.4rem .6rem;font-size:.9rem;text-align:left}
                th{background:#f2f2f2}
                h2{margin-top:2rem}
                </style></head><body>
                <h1>Relatorio de analise dos resultados das urnas</h1>
                """);
        sb.append("<h2>Rotinas executadas</h2><table><tr><th>Rotina</th><th>Achados</th></tr>");
        Object rotinas = dados.get("rotinas");
        if (rotinas instanceof Map<?, ?> mapa) {
            for (Map.Entry<?, ?> entrada : mapa.entrySet()) {
                sb.append("<tr><td>").append(entrada.getKey())
                  .append("</td><td>").append(entrada.getValue()).append("</td></tr>");
            }
        }
        sb.append("</table>");
        sb.append("<h2>Resumo dos achados</h2><table><tr><th>Rotina</th><th>Tipo</th>"
                + "<th>Severidade</th><th>Total</th></tr>");
        Object resumoAchados = dados.get("resumoAchados");
        if (resumoAchados instanceof List<?> lista) {
            for (Object item : lista) {
                Map<?, ?> linha = (Map<?, ?>) item;
                sb.append("<tr><td>").append(linha.get("rotina")).append("</td><td>")
                  .append(linha.get("tipo")).append("</td><td>").append(linha.get("severidade"))
                  .append("</td><td>").append(linha.get("total")).append("</td></tr>");
            }
        }
        sb.append("</table>");
        sb.append("<h2>Achados registrados</h2><table><tr><th>Rotina</th><th>Tipo</th>"
                + "<th>Severidade</th><th>UF</th><th>Municipio</th><th>Zona</th><th>Secao</th>"
                + "<th>Candidato</th><th>Diferenca</th></tr>");
        Object achadosLista = dados.get("achados");
        if (achadosLista instanceof List<?> listaAchados) {
            for (Object item : listaAchados) {
                Map<?, ?> linha = (Map<?, ?>) item;
                sb.append("<tr><td>").append(linha.get("rotina")).append("</td><td>")
                  .append(linha.get("tipo")).append("</td><td>").append(linha.get("severidade"))
                  .append("</td><td>").append(linha.get("uf")).append("</td><td>")
                  .append(linha.get("nm_municipio")).append("</td><td>").append(linha.get("nr_zona"))
                  .append("</td><td>").append(linha.get("nr_secao")).append("</td><td>")
                  .append(linha.get("candidato")).append("</td><td>")
                  .append(linha.get("diferenca")).append("</td></tr>");
            }
        }
        sb.append("</table></body></html>");
        return sb.toString();
    }
}
