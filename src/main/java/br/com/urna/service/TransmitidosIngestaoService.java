package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CargaRepository;
import java.io.InputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.stereotype.Service;

/**
 * Roteador dos pacotes transmitidos para totalizacao: cada entrada interna do
 * zip e encaminhada ao ingestor adequado (BU, LOG, RDV ou VOTA).
 */
@Service
public class TransmitidosIngestaoService {

    private final BuIngestaoService bu;
    private final LogIngestaoService log;
    private final RdvIngestaoService rdv;
    private final CargaRepository carga;

    public TransmitidosIngestaoService(BuIngestaoService bu, LogIngestaoService log,
                                       RdvIngestaoService rdv, CargaRepository carga) {
        this.bu = bu;
        this.log = log;
        this.rdv = rdv;
        this.carga = carga;
    }

    public void ingestarZip(ArquivoCatalogo arquivo, InputStream zipStream) throws Exception {
        int entradas = 0;
        try (ZipInputStream zip = new ZipInputStream(zipStream)) {
            ZipEntry entrada;
            while ((entrada = zip.getNextEntry()) != null) {
                if (entrada.isDirectory()) {
                    continue;
                }
                entradas++;
                String nome = entrada.getName().toLowerCase(Locale.ROOT);
                if (nome.endsWith(".json") && nome.contains("bu")) {
                    bu.ingestarBuJson(arquivo, zip, entrada.getName());
                } else if (nome.contains("log")) {
                    log.ingestarEntradaLog(arquivo, zip, entrada.getName());
                } else if (nome.contains("rdv") || nome.contains("vota")) {
                    rdv.ingestarEntrada(arquivo, zip, entrada.getName(), null);
                }
            }
        }
        carga.metadado(arquivo.id(), "resumo_ingestao", "transmitidos",
                "{\"entradas\":" + entradas + "}");
        if (entradas == 0) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "zip-transmitidos-vazio", null, 1);
        }
    }
}
