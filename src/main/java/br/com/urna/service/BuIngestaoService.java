package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.BrutoRepository;
import br.com.urna.repository.CargaRepository;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Ingestao do Boletim de Urna a partir dos zips bweb por UF/turno (um CSV por municipio). */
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
