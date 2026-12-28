package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CatalogoRepository;
import br.com.urna.service.LogUrnaService;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Leitura dos logs direto do zip remoto, por Range. */
@SpringBootTest
class LogUrnaIntegracaoTest extends PostgresTestSupport {

    private static final String LOG = """
            04/10/2026 08:00:00\tINFO\t02273095\tVOTA\tIdentificador do eleitor digitado pelo mesário\tA1
            04/10/2026 08:00:01\tINFO\t02273095\tVOTA\tSolicita digital. Tentativa [1] de [4]\tA1
            04/10/2026 08:00:09\tINFO\t02273095\tVOTA\tMesário 012345678901 habilitou o eleitor\tA1
            04/10/2026 08:00:10\tINFO\t02273095\tVOTA\tEleitor foi habilitado\tA1
            04/10/2026 08:00:50\tINFO\t02273095\tVOTA\tO voto do eleitor foi computado\tA1
            04/10/2026 08:01:00\tALERTA\t02273095\tVOTA\tO eleitor identificado já votou\tA1
            """;

    @Autowired
    LogUrnaService logs;

    @Autowired
    CatalogoRepository catalogo;

    private HttpServer servidor;
    private byte[] pacote;
    private ArquivoCatalogo arquivo;

    @BeforeEach
    void preparar() throws Exception {
        limparTabelasDeDados();
        Map<String, byte[]> entradas = new LinkedHashMap<>();
        for (String secao : new String[] {"0088", "0089"}) {
            String base = "o03220ac010150002" + secao;
            entradas.put(base + "-bu.dat", new byte[] {1, 2, 3});
            entradas.put(base + "-log.jez", zip(Map.of("logd.dat", LOG.getBytes(StandardCharsets.ISO_8859_1))));
            entradas.put(base + "-rdv.dat", new byte[] {4, 5});
        }
        pacote = zip(entradas);
        servidor = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        servidor.createContext("/", troca -> {
            String[] faixa = troca.getRequestHeaders().getFirst("Range").substring("bytes=".length()).split("-", -1);
            int de = faixa[0].isEmpty() ? Math.max(0, pacote.length - Integer.parseInt(faixa[1])) : Integer.parseInt(faixa[0]);
            int ate = faixa[0].isEmpty() ? pacote.length : Math.min(pacote.length, Integer.parseInt(faixa[1]) + 1);
            byte[] corpo = Arrays.copyOfRange(pacote, de, ate);
            troca.getResponseHeaders().add("Content-Range", "bytes " + de + "-" + (ate - 1) + "/" + pacote.length);
            troca.sendResponseHeaders(206, corpo.length);
            troca.getResponseBody().write(corpo);
            troca.close();
        });
        servidor.start();
        FixturesCarga.inserirArquivo(catalogo, "log-ac", "resultados-2026-arquivos-transmitidos", "AC - transmitidos",
                "http://localhost:" + servidor.getAddress().getPort() + "/ac.zip", "transmitidos", "transmitidos", "AC", 1);
        arquivo = FixturesCarga.buscar(catalogo, "log-ac");
    }

    @AfterEach
    void parar() {
        servidor.stop(0);
    }

    @Test
    void gravaResumoSemIdentificadoresERetomaSemDuplicar() throws Exception {
        assertTrue(logs.ingerir(arquivo, 2026, () -> false));
        jdbc.update("delete from urna_log where nr_secao = 89");
        assertTrue(logs.ingerir(arquivo, 2026, () -> false));

        assertEquals(2, contar("urna_log"));
        assertEquals("AC 1015 2 1 0 1 0 1 1 1 1 32 {1} {1} 5 4", jdbc.queryForObject("""
                select concat_ws(' ', uf, cd_municipio, nr_zona, qt_habilitados, qt_por_biometria,
                       qt_digital_nao_reconhecida, qt_sem_tentar_digital, qt_liberados_mesario, qt_votos,
                       qt_tentativas_digital, qt_ja_votou, faixa_inicial, habilitados_por_faixa,
                       sem_biometria_por_faixa, bu_tamanho, rdv_tamanho)
                from urna_log where nr_secao = 88""", String.class));
        assertEquals(2, jdbc.queryForObject("""
                select count(*) from urna_log_evento e join urna_log_tipo t on t.id = e.tipo_id
                where t.mensagem = 'O eleitor identificado já votou' and e.faixa = 32""", Integer.class));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from urna_log_tipo where mensagem ~ '[0-9]'", Integer.class));
    }

    @Test
    void urnaTrocadaSomaOsVotosDoLogAnteriorSemRepetirLinhas() throws Exception {
        String depois = LOG.replace("08:0", "09:0").replace("02273095", "02047973").replace("A1", "B2");
        byte[] anterior = zip(Map.of("logd.dat", LOG.getBytes(StandardCharsets.ISO_8859_1)));
        // o log novo repete a primeira linha do antigo
        byte[] atual = (LOG.lines().findFirst().orElseThrow() + "\n" + depois).getBytes(StandardCharsets.ISO_8859_1);
        pacote = zip(Map.of("o03220ac0101500020088-log.jez", zip(Map.of("0204-01.jez", anterior, "logd.dat", atual))));

        logs.ingerir(arquivo, 2026, () -> false);

        assertEquals("2 2 2 1 02047973", jdbc.queryForObject("""
                select concat_ws(' ', qt_votos, qt_habilitados, qt_ja_votou, qt_logs_anteriores, urna_serial)
                from urna_log""", String.class));
    }

    @Test
    void releOOriginalPelaReferenciaComOTituloMascarado() throws Exception {
        logs.ingerir(arquivo, 2026, () -> false);

        String original = logs.original("AC", 1015, 2, 88, 1).orElseThrow();

        assertTrue(original.contains("Mesário ************ habilitou o eleitor"));
        assertFalse(original.contains("012345678901"));
        assertTrue(logs.original("AC", 1015, 2, 999, 1).isEmpty());
    }

    @Test
    void logCorrompidoERejeitadoSemPerderOsDemais() {
        // estraga os dados comprimidos do primeiro .jez; o CRC ou o inflate acusam
        String nome = "o03220ac0101500020088-log.jez";
        int inicio = new String(pacote, StandardCharsets.ISO_8859_1).indexOf(nome) + nome.length();
        Arrays.fill(pacote, inicio + 20, inicio + 60, (byte) 0x55);

        assertThrows(java.io.IOException.class, () -> logs.ingerir(arquivo, 2026, () -> false));

        assertEquals(1, contar("urna_log"));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from carga_rejeitado where motivo = 'log-ilegivel'", Integer.class));
    }

    @Test
    void paradaSolicitadaInterrompeAntesDoFim() throws Exception {
        assertFalse(logs.ingerir(arquivo, 2026, () -> true));
        assertEquals(0, contar("urna_log"));
    }

    private int contar(String tabela) {
        return jdbc.queryForObject("select count(*) from " + tabela, Integer.class);
    }

    private static byte[] zip(Map<String, byte[]> entradas) throws Exception {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(saida)) {
            for (Map.Entry<String, byte[]> e : entradas.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return saida.toByteArray();
    }
}
