package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.urna.config.AppProperties;
import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.domain.Camada;
import br.com.urna.domain.EstadoArquivo;
import br.com.urna.repository.CatalogoRepository;
import br.com.urna.service.DownloadService;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class DownloadIntegracaoTest extends PostgresTestSupport {

    private static HttpServer servidor;
    private static byte[] CONTEUDO;
    private static String SHA512_VALIDO;
    private static String BASE_URL;

    @Autowired
    CatalogoRepository catalogo;

    @Autowired
    DownloadService downloadPadrao;

    private DownloadService downloadComMarcaDagua(long marcaAgua) {
        AppProperties props = new AppProperties("http://localhost", pastaTemporaria.toString(),
                pastaTemporaria.resolve("reports").toString(), true, marcaAgua);
        return new DownloadService(catalogo, props, marcaAgua);
    }

    @BeforeAll
    static void subirServidor() throws Exception {
        CONTEUDO = "conteudo-do-zip-2026".getBytes(StandardCharsets.UTF_8);
        MessageDigest digest = MessageDigest.getInstance("SHA-512");
        SHA512_VALIDO = HexFormat.of().formatHex(digest.digest(CONTEUDO));
        servidor = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress(0), 0);
        servidor.createContext("/a.zip", troca -> {
            troca.getResponseHeaders().add("Content-Type", "application/zip");
            troca.sendResponseHeaders(200, CONTEUDO.length);
            try (OutputStream corpo = troca.getResponseBody()) {
                corpo.write(CONTEUDO);
            }
        });
        servidor.createContext("/a.zip.sha512", troca -> {
            byte[] corpo = (SHA512_VALIDO + "  a.zip\n").getBytes(StandardCharsets.UTF_8);
            troca.sendResponseHeaders(200, corpo.length);
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write(corpo);
            }
        });
        servidor.createContext("/b.zip", troca -> {
            troca.sendResponseHeaders(200, CONTEUDO.length);
            try (OutputStream corpo = troca.getResponseBody()) {
                corpo.write(CONTEUDO);
            }
        });
        servidor.createContext("/b.zip.sha512", troca -> {
            byte[] corpo = ("0" + SHA512_VALIDO.substring(1)).getBytes(StandardCharsets.UTF_8);
            troca.sendResponseHeaders(200, corpo.length);
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write(corpo);
            }
        });
        // sem .sha512 (404): so o conteudo final comprova a retomada
        servidor.createContext("/range/r.zip", troca -> {
            String range = troca.getRequestHeaders().getFirst("Range");
            int inicio = range == null ? 0 : Integer.parseInt(range.replaceAll("\\D", ""));
            if (inicio >= CONTEUDO.length) {
                troca.sendResponseHeaders(416, -1);
                troca.close();
                return;
            }
            troca.sendResponseHeaders(range == null ? 200 : 206, CONTEUDO.length - inicio);
            try (OutputStream corpo = troca.getResponseBody()) {
                corpo.write(CONTEUDO, inicio, CONTEUDO.length - inicio);
            }
        });
        servidor.createContext("/range/r.zip.sha512", troca -> {
            troca.sendResponseHeaders(404, -1);
            troca.close();
        });
        servidor.createContext("/c.zip", troca -> troca.sendResponseHeaders(200, -1));
        servidor.start();
        BASE_URL = "http://127.0.0.1:" + servidor.getAddress().getPort();
    }

    @AfterAll
    static void encerrarServidor() {
        if (servidor != null) {
            servidor.stop(0);
        }
    }

    @BeforeEach
    void limpar() {
        limparTabelasDeDados();
    }

    @Test
    void baixaVerificaChecksumERegistraEstado() throws Exception {
        long id = FixturesCarga.inserirArquivo(catalogo, "dl-a", "resultados-2026",
                "pacote-a", BASE_URL + "/a.zip", "csv", "votacao_secao", "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "dl-a");

        assertTrue(downloadPadrao.garantirBaixado(arquivo));

        ArquivoCatalogo atualizado = FixturesCarga.buscar(catalogo, "dl-a");
        assertEquals(EstadoArquivo.BAIXADO, atualizado.estado());
        assertEquals(SHA512_VALIDO, atualizado == null ? null : jdbc.queryForObject(
                "select checksum_sha512 from carga_arquivo where id = ?", String.class, id));
        Path local = Path.of(jdbc.queryForObject(
                "select arquivo_local from carga_arquivo where id = ?", String.class, id));
        assertTrue(Files.exists(local));
        assertTrue(Files.size(local) > 0);

        assertTrue(downloadPadrao.garantirBaixado(atualizado));
        assertEquals(EstadoArquivo.BAIXADO, FixturesCarga.buscar(catalogo, "dl-a").estado());
    }

    @Test
    void retomadaContinuaDoTrechoJaBaixado() throws Exception {
        assertConteudoAposParcial("dl-r1", "/range/r.zip", java.util.Arrays.copyOf(CONTEUDO, 8));
    }

    @Test
    void retomadaComServidorSemRangeSubstituiOTrecho() throws Exception {
        assertConteudoAposParcial("dl-r2", "/a.zip", java.util.Arrays.copyOf(CONTEUDO, 8));
    }

    @Test
    void trechoRecusadoPeloServidorBaixaDoInicio() throws Exception {
        assertConteudoAposParcial("dl-r3", "/range/r.zip", new byte[CONTEUDO.length + 5]);
    }

    private void assertConteudoAposParcial(String recurso, String caminho, byte[] trecho) throws Exception {
        long id = FixturesCarga.inserirArquivo(catalogo, recurso, "resultados-2026", recurso,
                BASE_URL + caminho, "csv", "votacao_secao", "MG", 1);
        Path staging = Files.createDirectories(pastaTemporaria.resolve("staging"));
        Files.write(staging.resolve(id + "-" + recurso + ".part"), trecho);

        assertTrue(downloadPadrao.garantirBaixado(FixturesCarga.buscar(catalogo, recurso)));

        Path local = Path.of(FixturesCarga.buscar(catalogo, recurso).arquivoLocal());
        assertEquals(new String(CONTEUDO, StandardCharsets.UTF_8), Files.readString(local));
    }

    @Test
    void checksumDivergenteRegistraErroENaoMoveParaBaixado() throws Exception {
        FixturesCarga.inserirArquivo(catalogo, "dl-b", "resultados-2026", "pacote-b",
                BASE_URL + "/b.zip", "csv", "votacao_secao", "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "dl-b");

        assertFalse(downloadPadrao.garantirBaixado(arquivo));
        assertEquals(EstadoArquivo.ERRO, FixturesCarga.buscar(catalogo, "dl-b").estado());
        String erro = jdbc.queryForObject("select erro from carga_arquivo where resource_id = 'dl-b'",
                String.class);
        assertTrue(erro != null && erro.contains("checksum"));
    }

    @Test
    void marcaDaguaDeDiscoBloqueiaNovosDownloads() throws Exception {
        FixturesCarga.inserirArquivo(catalogo, "dl-c", "resultados-2026", "pacote-c",
                BASE_URL + "/c.zip", "csv", "votacao_secao", "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "dl-c");

        DownloadService bloqueado = downloadComMarcaDagua(Long.MAX_VALUE / 2);
        assertFalse(bloqueado.garantirBaixado(arquivo));
        assertEquals(EstadoArquivo.ERRO, FixturesCarga.buscar(catalogo, "dl-c").estado());
        String erro = jdbc.queryForObject("select erro from carga_arquivo where resource_id = 'dl-c'",
                String.class);
        assertTrue(erro != null && erro.contains("espaco-em-disco"));
    }

    @Test
    void descartarZipConfiguradoRemoveArquivoLocal() throws Exception {
        FixturesCarga.inserirArquivo(catalogo, "dl-d", "resultados-2026", "pacote-d",
                BASE_URL + "/a.zip", "csv", "votacao_secao", "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "dl-d");
        assertTrue(downloadPadrao.garantirBaixado(arquivo));

        ArquivoCatalogo baixado = FixturesCarga.buscar(catalogo, "dl-d");
        assertEquals(Camada.CSV, baixado.camada());
        DownloadService descartavel = new DownloadService(catalogo,
                new AppProperties("http://localhost", pastaTemporaria.resolve("staging").toString(),
                        pastaTemporaria.resolve("reports").toString(), false, 0L), 0L);
        descartavel.descartarSeConfigurado(baixado);
        String local = jdbc.queryForObject(
                "select arquivo_local from carga_arquivo where resource_id = 'dl-d'", String.class);
        assertEquals(baixado.arquivoLocal(), local);
    }
}
