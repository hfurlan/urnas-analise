package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.urna.controller.CargaController;
import br.com.urna.repository.CargaRepository;
import br.com.urna.repository.CatalogoRepository;
import br.com.urna.service.CargaService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Passo a passo completo da carga: ingestao em ordem, retomada, erros e reinicio. */
@SpringBootTest
class CargaIntegracaoTest extends PostgresTestSupport {

    private static final String CSV_SECAO = """
            SG_UF;CD_MUNICIPIO;NM_MUNICIPIO;NR_ZONA;NR_SECAO;NR_TURNO;CD_CARGO;NR_VOTAVEL;NM_VOTAVEL;NR_PARTIDO;SG_PARTIDO;QT_VOTOS
            MG;43100;Belo Horizonte;1;10;1;1;10;Candidato A;11;PP;7
            MG;43100;Belo Horizonte;1;11;1;1;10;Candidato A;11;PP;9
            """;

    @Autowired
    CargaService carga;

    @Autowired
    CargaController controller;

    @Autowired
    CargaRepository execucoes;

    @Autowired
    CatalogoRepository catalogo;

    @BeforeEach
    void limpar() {
        limparTabelasDeDados();
    }

    @Test
    void carregaTudoNaOrdemDasCamadasEReconstroiDimensoesEResumos() throws Exception {
        arquivoBaixado("corr", "correspondencia", "correspondencia", "A;B\n1;2\n");
        arquivoBaixado("secao", "csv", "votacao_secao", CSV_SECAO);

        Map<String, Object> execucao = executarCarga();

        assertEquals("CONCLUIDA", execucao.get("estado"));
        assertEquals(2, execucao.get("arquivos_totais"));
        assertEquals(2, execucao.get("arquivos_concluidos"));
        assertEquals(List.of("csv", "correspondencia"), jdbc.queryForList("""
                select a.camada from carga_checkpoint c join carga_arquivo a on a.id = c.arquivo_id
                order by c.id""", String.class));
        assertEquals("Belo Horizonte", jdbc.queryForObject(
                "select nm_municipio from municipio where cd_municipio = 43100", String.class));
        assertEquals("PP", jdbc.queryForObject(
                "select sg_partido from partido where nr_partido = '11'", String.class));
        assertEquals(16, jdbc.queryForObject(
                "select qt_votos from mv_resumo_cargo_uf where nr_votavel = '10'", Integer.class));
    }

    @Test
    void iniciarDeNovoIgnoraArquivosJaIngeridos() throws Exception {
        // sem arquivo local e com url invalida: qualquer tentativa de download falharia
        long id = FixturesCarga.inserirArquivo(catalogo, "ingerido", "resultados-2026", "ingerido",
                "http://localhost:1/x.zip", "csv", "votacao_secao", "MG", 1);
        catalogo.registrarIngerido(id);

        Map<String, Object> execucao = executarCarga();

        assertEquals("CONCLUIDA", execucao.get("estado"));
        assertEquals(0, execucao.get("arquivos_totais"));
        assertEquals("INGERIDO", jdbc.queryForObject(
                "select estado from carga_arquivo where id = ?", String.class, id));
    }

    @Test
    void falhaDeDownloadPreservaOMotivoENaoInterrompeACarga() throws Exception {
        HttpServer servidor = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        servidor.start(); // sem contexto registrado: responde 404
        try {
            long falho = FixturesCarga.inserirArquivo(catalogo, "falho", "resultados-2026", "falho",
                    "http://localhost:" + servidor.getAddress().getPort() + "/x.zip",
                    "csv", "votacao_secao", "AC", 1);
            arquivoBaixado("secao", "csv", "votacao_secao", CSV_SECAO);

            Map<String, Object> execucao = executarCarga();

            assertEquals("CONCLUIDA_COM_ERROS", execucao.get("estado"));
            assertEquals(1, execucao.get("arquivos_concluidos"));
            assertEquals("download falhou com HTTP 404", jdbc.queryForObject(
                    "select erro from carga_arquivo where id = ?", String.class, falho));
        } finally {
            servidor.stop(0);
        }
    }

    @Test
    void bancoImpedeDuasExecucoesAtivas() {
        execucoes.criarExecucao(2026, 0);
        assertThrows(IllegalStateException.class, () -> execucoes.criarExecucao(2026, 0));
    }

    @Test
    void reiniciarExigeConfirmacaoNaUrlEApagaTudo() throws Exception {
        arquivoBaixado("secao", "csv", "votacao_secao", CSV_SECAO);
        executarCarga();
        long boletim = jdbc.queryForObject("""
                insert into boletim_urna (arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno)
                values (1, 'MG', 43100, 1, 10, 1) returning id""", Long.class);
        jdbc.update("insert into bu_voto (boletim_id, arquivo_id) values (?, 1)", boletim);
        var http = MockMvcBuilders.standaloneSetup(controller).build();

        // o contrato antigo (escopo no corpo) nao pode disparar a limpeza total
        http.perform(post("/api/carga/reiniciar").contentType(MediaType.APPLICATION_JSON)
                .content("{\"confirmar\": true, \"escopo\": \"camada\", \"camada\": \"bu\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(2, contar("bruto_votacao_secao"));

        http.perform(post("/api/carga/reiniciar").param("confirmar", "true")).andExpect(status().isOk());
        for (String tabela : List.of("bruto_votacao_secao", "boletim_urna", "bu_voto", "municipio",
                "carga_arquivo", "carga_execucao")) {
            assertEquals(0, contar(tabela), tabela);
        }
    }

    private int contar(String tabela) {
        return jdbc.queryForObject("select count(*) from " + tabela, Integer.class);
    }

    private void arquivoBaixado(String nome, String camada, String tipo, String csv) throws Exception {
        Path zip = FixturesCarga.zipComEntradas(pastaTemporaria, nome + ".zip",
                Map.of(nome + ".csv", FixturesCarga.csv(new StringBuilder(csv))));
        long id = FixturesCarga.inserirArquivo(catalogo, nome, "resultados-2026", nome,
                zip.toUri().toString(), camada, tipo, "MG", 1);
        catalogo.registrarBaixado(id, 1, "", zip.toString());
    }

    private Map<String, Object> executarCarga() throws InterruptedException {
        long id = carga.iniciar(2026);
        long limite = System.nanoTime() + 30_000_000_000L;
        while ((boolean) carga.status().get("executando") && System.nanoTime() < limite) {
            Thread.sleep(50);
        }
        assertFalse((boolean) carga.status().get("executando"), "carga nao terminou a tempo");
        return execucoes.detalheExecucao(id);
    }
}
