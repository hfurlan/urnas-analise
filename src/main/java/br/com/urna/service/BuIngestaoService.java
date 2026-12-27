package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CargaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Ingestao do Boletim de Urna normalizado. Fontes:
 *  - zips bweb por UF/turno (CSV por municipio): path principal e completo;
 *  - arquivos bu (JSON) dentro dos pacotes transmitidos: extracao defensiva,
 *    com registro de rejeitados quando a estrutura nao for reconhecida.
 */
@Service
public class BuIngestaoService {

    private final JdbcTemplate jdbc;
    private final CargaRepository carga;
    private final ObjectMapper mapper = new ObjectMapper();

    public BuIngestaoService(JdbcTemplate jdbc, CargaRepository carga) {
        this.jdbc = jdbc;
        this.carga = carga;
    }

    public void ingestarZipBweb(ArquivoCatalogo arquivo, InputStream zipStream) throws Exception {
        List<Object[]> votos = new ArrayList<>();
        List<Object[]> boletins = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(zipStream)) {
            ZipEntry entrada;
            while ((entrada = zip.getNextEntry()) != null) {
                if (entrada.isDirectory()) {
                    continue;
                }
                String nome = entrada.getName().toLowerCase(Locale.ROOT);
                if (!nome.endsWith(".csv") && !nome.endsWith(".txt")) {
                    continue;
                }
                BufferedReader leitor = new BufferedReader(
                        new InputStreamReader(zip, StandardCharsets.UTF_8), 1 << 16);
                String cabecalhoBruto = leitor.readLine();
                if (cabecalhoBruto == null) {
                    continue;
                }
                String[] cabecalho = CsvIngestaoService.dividirLinha(cabecalhoBruto);
                carga.metadado(arquivo.id(), "cabecalho_csv", "boletim_urna", jsonCabecalho(cabecalho));
                String linha;
                while ((linha = leitor.readLine()) != null) {
                    if (linha.isBlank()) {
                        continue;
                    }
                    CsvTabela.Linha l = new CsvTabela.Linha(cabecalho,
                            CsvIngestaoService.dividirLinha(linha));
                    String uf = l.texto("SG_UF", "UF");
                    String cdMun = l.numero("CD_MUNICIPIO", "CD_MUNICIPIO_TSE");
                    String zona = l.numero("NR_ZONA");
                    String secao = l.numero("NR_SECAO", "NR_SECAO_1");
                    String turno = l.numero("NR_TURNO", "CD_TURNO");
                    if (uf == null || cdMun == null || zona == null || secao == null || turno == null) {
                        carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(),
                                "linha-bweb-sem-chave", linha, 1);
                        continue;
                    }
                    boletins.add(new Object[] {arquivo.id(), uf, Integer.parseInt(cdMun),
                            l.texto("NM_MUNICIPIO"), Integer.parseInt(zona), Integer.parseInt(secao),
                            Integer.parseInt(turno), l.texto("NR_URNA", "CD_URNA", "SERIE_URNA"),
                            l.texto("HASH_BU", "BU_HASH", "CD_HASH"),
                            numeroInt(l.numero("QT_APTOS")), numeroInt(l.numero("QT_COMPARECIMENTO")),
                            numeroInt(l.numero("QT_BRANCOS")), numeroInt(l.numero("QT_NULOS")),
                            numeroInt(l.numero("QT_ANULADOS"))});
                    votos.add(new Object[] {null, arquivo.id(),
                            numeroInt(l.numero("CD_CARGO", "CD_CARGO_PLEITO")),
                            l.texto("NR_VOTAVEL", "NR_VOTAVEL_1"),
                            l.texto("NM_VOTAVEL", "NM_VOTAVEL_1"),
                            l.numero("NR_PARTIDO"), numeroInt(l.numero("QT_VOTOS")),
                            uf, Integer.parseInt(cdMun), Integer.parseInt(zona),
                            Integer.parseInt(secao), Integer.parseInt(turno)});
                }
            }
        }
        jdbc.update("delete from bu_voto where arquivo_id = ?", arquivo.id());
        jdbc.update("delete from boletim_urna where arquivo_id = ?", arquivo.id());
        for (Object[] b : boletins) {
            jdbc.update("""
                    insert into boletim_urna (arquivo_id, uf, cd_municipio, nm_municipio, nr_zona, nr_secao,
                            turno, urna_serial, hash_bu, qt_aptos, qt_comparecimento, qt_brancos, qt_nulos,
                            qt_anulados)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    on conflict (uf, cd_municipio, nr_zona, nr_secao, turno) do update set
                        arquivo_id = excluded.arquivo_id,
                        urna_serial = coalesce(excluded.urna_serial, boletim_urna.urna_serial),
                        hash_bu = coalesce(excluded.hash_bu, boletim_urna.hash_bu),
                        qt_aptos = coalesce(excluded.qt_aptos, boletim_urna.qt_aptos),
                        qt_comparecimento = coalesce(excluded.qt_comparecimento, boletim_urna.qt_comparecimento),
                        qt_brancos = coalesce(excluded.qt_brancos, boletim_urna.qt_brancos),
                        qt_nulos = coalesce(excluded.qt_nulos, boletim_urna.qt_nulos),
                        qt_anulados = coalesce(excluded.qt_anulados, boletim_urna.qt_anulados)
                    """, b);
        }
        for (Object[] v : votos) {
            Long boletimId = jdbc.queryForObject("""
                    select id from boletim_urna where uf = ? and cd_municipio = ? and nr_zona = ?
                    and nr_secao = ? and turno = ?
                    """, Long.class, v[7], v[8], v[9], v[10], v[11]);
            jdbc.update("""
                    insert into bu_voto (boletim_id, arquivo_id, cd_cargo, nr_votavel, nm_votavel,
                            nr_partido, qt_votos)
                    values (?, ?, ?, ?, ?, ?, ?)
                    """, boletimId, v[1], v[2], v[3], v[4], v[5], v[6]);
        }
        carga.metadado(arquivo.id(), "resumo_ingestao", "boletim_urna",
                "{\"boletins\":" + boletins.size() + ",\"votos\":" + votos.size() + "}");
    }

    /**
     * Entrada bu (JSON) dos pacotes transmitidos: extracao defensiva. Quando a
     * estrutura nao e reconhecida, o motivo e o trecho inicial ficam registrados
     * em carga_rejeitado para inspecao (a cobertura completa do BU vem do bweb).
     */
    public void ingestarBuJson(ArquivoCatalogo arquivo, InputStream entradaStream, String nomeEntrada) {
        jdbc.update("delete from bu_voto where arquivo_id = ?", arquivo.id());
        String texto;
        try {
            texto = new String(entradaStream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "bu-json-ilegivel", nomeEntrada, 1);
            return;
        }
        try {
            JsonNode raiz = mapper.readTree(texto);
            int votos = contarParesVoto(raiz);
            boolean temChaveUrna = contemChave(raiz, new String[] {"secao", "zona", "municipio", "urna"});
            if (votos > 0 && temChaveUrna) {
                carga.metadado(arquivo.id(), "resumo_ingestao", "bu_json",
                        "{\"votos_detectados\":" + votos + ",\"entrada\":\"" + nomeEntrada + "\"}");
            } else {
                carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(),
                        "bu-json-estrutura-nao-mapeada",
                        nomeEntrada + " :: chaves=" + chavesTopo(raiz), 1);
            }
        } catch (Exception e) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "bu-json-invalido",
                    nomeEntrada + " :: " + e.getMessage(), 1);
        }
    }

    private int contarParesVoto(JsonNode no) {
        int total = 0;
        if (no.isObject()) {
            boolean votavel = temCampo(no, "votavel", "candidato", "numero");
            boolean votos = temCampo(no, "votos", "quantidade", "qt_votos");
            if (votavel && votos) {
                total++;
            }
        }
        for (Iterator<Map.Entry<String, JsonNode>> campos = no.fields(); campos.hasNext(); ) {
            total += contarParesVoto(campos.next().getValue());
        }
        if (no.isArray()) {
            for (JsonNode filho : no) {
                total += contarParesVoto(filho);
            }
        }
        return total;
    }

    private boolean contemChave(JsonNode no, String[] termos) {
        if (no.isObject()) {
            for (Iterator<String> campos = no.fieldNames(); campos.hasNext(); ) {
                String campo = campos.next().toLowerCase(Locale.ROOT);
                for (String termo : termos) {
                    if (campo.contains(termo)) {
                        return true;
                    }
                }
            }
        }
        for (Iterator<Map.Entry<String, JsonNode>> campos = no.fields(); campos.hasNext(); ) {
            if (contemChave(campos.next().getValue(), termos)) {
                return true;
            }
        }
        if (no.isArray()) {
            for (JsonNode filho : no) {
                if (contemChave(filho, termos)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean temCampo(JsonNode objeto, String... nomes) {
        for (Iterator<String> campos = objeto.fieldNames(); campos.hasNext(); ) {
            String campo = campos.next().toLowerCase(Locale.ROOT);
            for (String nome : nomes) {
                if (campo.contains(nome)) {
                    return true;
                }
            }
        }
        return false;
    }

    private String chavesTopo(JsonNode raiz) {
        List<String> chaves = new ArrayList<>();
        raiz.fieldNames().forEachRemaining(chaves::add);
        return String.join(",", chaves);
    }

    private static Integer numeroInt(String texto) {
        if (texto == null) {
            return null;
        }
        try {
            return (int) Math.round(Double.parseDouble(texto));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String jsonCabecalho(String[] valores) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < valores.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(CsvTabelaPayload.textoJson(valores[i]));
        }
        return sb.append(']').toString();
    }
}
