package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.BrutoRepository;
import br.com.urna.repository.CargaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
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

    private static final String[] COLUNAS_VOTO = {
            "boletim_id", "arquivo_id", "cd_cargo", "nr_votavel", "nm_votavel", "nr_partido", "qt_votos"};

    private record ChaveBoletim(String uf, int municipio, int zona, int secao, int turno) {
    }

    private record Boletim(long id, int aptos, int comparecimento) {
    }

    private final JdbcTemplate jdbc;
    private final BrutoRepository bruto;
    private final CargaRepository carga;
    private final ObjectMapper mapper = new ObjectMapper();

    public BuIngestaoService(JdbcTemplate jdbc, BrutoRepository bruto, CargaRepository carga) {
        this.jdbc = jdbc;
        this.bruto = bruto;
        this.carga = carga;
    }

    /**
     * Ingestao em streaming: o boletim e gravado na primeira linha de cada
     * secao e os votos seguem por COPY, sem reter o arquivo em memoria.
     */
    public void ingestarZipBweb(ArquivoCatalogo arquivo, InputStream zipStream) throws Exception {
        jdbc.update("delete from bu_voto where arquivo_id = ?", arquivo.id());
        jdbc.update("delete from boletim_urna where arquivo_id = ?", arquivo.id());
        Map<ChaveBoletim, Boletim> boletins = new HashMap<>();
        long votos = 0;
        try (ZipInputStream zip = new ZipInputStream(zipStream)) {
            ZipEntry entrada;
            while ((entrada = zip.getNextEntry()) != null) {
                if (entrada.isDirectory() || !entrada.getName().toLowerCase(Locale.ROOT).endsWith(".csv")) {
                    continue;
                }
                LeitorCsv leitor = new LeitorCsv(zip);
                if (leitor.cabecalho() == null) {
                    continue;
                }
                carga.metadado(arquivo.id(), "cabecalho_csv", "boletim_urna",
                        CsvIngestaoService.jsonArray(leitor.cabecalho()));
                votos += bruto.copiar("bu_voto", COLUNAS_VOTO, () -> proximoVoto(arquivo, leitor, boletins));
            }
        }
        carga.metadado(arquivo.id(), "resumo_ingestao", "boletim_urna",
                "{\"boletins\":" + boletins.size() + ",\"votos\":" + votos + "}");
    }

    private String[] proximoVoto(ArquivoCatalogo arquivo, LeitorCsv leitor, Map<ChaveBoletim, Boletim> boletins) {
        CsvTabela.Linha l;
        while ((l = leitor.proxima()) != null) {
            String uf = l.texto("SG_UF", "UF");
            Integer municipio = numeroInt(l.numero("CD_MUNICIPIO", "CD_MUNICIPIO_TSE"));
            Integer zona = numeroInt(l.numero("NR_ZONA"));
            Integer secao = numeroInt(l.numero("NR_SECAO", "NR_SECAO_1"));
            Integer turno = numeroInt(l.numero("NR_TURNO", "CD_TURNO"));
            if (uf == null || municipio == null || zona == null || secao == null || turno == null) {
                carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(),
                        "linha-bweb-sem-chave", String.join(";", l.valores()), 1);
                continue;
            }
            ChaveBoletim chave = new ChaveBoletim(uf, municipio, zona, secao, turno);
            int aptos = zeroSeNulo(numeroInt(l.numero("QT_APTOS")));
            int comparecimento = zeroSeNulo(numeroInt(l.numero("QT_COMPARECIMENTO")));
            Boletim boletim = boletins.get(chave);
            if (boletim == null) {
                boletim = new Boletim(gravarBoletim(arquivo.id(), chave, l), aptos, comparecimento);
                boletins.put(chave, boletim);
            } else if (aptos > boletim.aptos() || comparecimento > boletim.comparecimento()) {
                boletim = ampliarEleitorado(boletim, aptos, comparecimento);
                boletins.put(chave, boletim);
            }
            return new String[] {
                    Long.toString(boletim.id()),
                    arquivo.id().toString(),
                    l.numero("CD_CARGO", "CD_CARGO_PLEITO", "CD_CARGO_PERGUNTA"),
                    l.texto("NR_VOTAVEL", "NR_VOTAVEL_1"),
                    l.texto("NM_VOTAVEL", "NM_VOTAVEL_1"),
                    l.numero("NR_PARTIDO"),
                    l.numero("QT_VOTOS")};
        }
        return null;
    }

    /**
     * Aptos e comparecimento variam por cargo na mesma secao (quem vota em
     * transito, por exemplo, pode votar so para presidente). O boletim guarda o
     * maior valor, que e o eleitorado da urna.
     */
    private Boletim ampliarEleitorado(Boletim atual, int aptos, int comparecimento) {
        Boletim novo = new Boletim(atual.id(), Math.max(atual.aptos(), aptos),
                Math.max(atual.comparecimento(), comparecimento));
        jdbc.update("update boletim_urna set qt_aptos = ?, qt_comparecimento = ? where id = ?",
                novo.aptos(), novo.comparecimento(), novo.id());
        return novo;
    }

    private Long gravarBoletim(long arquivoId, ChaveBoletim chave, CsvTabela.Linha l) {
        return jdbc.queryForObject("""
                insert into boletim_urna (arquivo_id, uf, cd_municipio, nm_municipio, nr_zona, nr_secao,
                        turno, urna_serial, hash_bu, qt_aptos, qt_comparecimento, qt_brancos, qt_nulos,
                        qt_anulados, qt_biometria_sem_habilitacao, aberta_em, encerrada_em)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamp, ?::timestamp)
                on conflict (uf, cd_municipio, nr_zona, nr_secao, turno) do update set
                    arquivo_id = excluded.arquivo_id,
                    urna_serial = coalesce(excluded.urna_serial, boletim_urna.urna_serial),
                    hash_bu = coalesce(excluded.hash_bu, boletim_urna.hash_bu),
                    qt_aptos = coalesce(excluded.qt_aptos, boletim_urna.qt_aptos),
                    qt_comparecimento = coalesce(excluded.qt_comparecimento, boletim_urna.qt_comparecimento),
                    qt_brancos = coalesce(excluded.qt_brancos, boletim_urna.qt_brancos),
                    qt_nulos = coalesce(excluded.qt_nulos, boletim_urna.qt_nulos),
                    qt_anulados = coalesce(excluded.qt_anulados, boletim_urna.qt_anulados),
                    qt_biometria_sem_habilitacao = coalesce(excluded.qt_biometria_sem_habilitacao,
                            boletim_urna.qt_biometria_sem_habilitacao),
                    aberta_em = coalesce(excluded.aberta_em, boletim_urna.aberta_em),
                    encerrada_em = coalesce(excluded.encerrada_em, boletim_urna.encerrada_em)
                returning id
                """, Long.class, arquivoId, chave.uf(), chave.municipio(), l.texto("NM_MUNICIPIO"),
                chave.zona(), chave.secao(), chave.turno(),
                l.texto("NR_URNA", "CD_URNA", "SERIE_URNA", "NR_URNA_EFETIVADA"),
                l.texto("HASH_BU", "BU_HASH", "CD_HASH"),
                numeroInt(l.numero("QT_APTOS")), numeroInt(l.numero("QT_COMPARECIMENTO")),
                numeroInt(l.numero("QT_BRANCOS")), numeroInt(l.numero("QT_NULOS")),
                numeroInt(l.numero("QT_ANULADOS")),
                numeroInt(l.numero("QT_ELEI_BIOM_SEM_HABILITACAO")),
                l.texto("DT_ABERTURA"), l.texto("DT_ENCERRAMENTO"));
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

    private static int zeroSeNulo(Integer valor) {
        return valor == null ? 0 : valor;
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
}
