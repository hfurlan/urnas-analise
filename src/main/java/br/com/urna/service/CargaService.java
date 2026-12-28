package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.domain.Camada;
import br.com.urna.repository.CargaRepository;
import br.com.urna.repository.CatalogoRepository;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Carga completa de uma eleicao, sempre com o mesmo passo a passo: baixar e
 * ingerir todos os arquivos pendentes do inventario (na ordem do enum Camada)
 * e, ao fim, reconstruir dimensoes e resumos.
 */
@Service
public class CargaService {

    private static final Logger log = LoggerFactory.getLogger(CargaService.class);

    private static final String CONCLUIDA = "CONCLUIDA";
    private static final String CONCLUIDA_COM_ERROS = "CONCLUIDA_COM_ERROS";
    private static final String PARADA = "PARADA";

    private final CatalogoRepository catalogo;
    private final CargaRepository carga;
    private final DownloadService download;
    private final CsvIngestaoService csv;
    private final BuIngestaoService bu;
    private final LogUrnaService logs;
    private final DimensaoService dimensao;
    private final ResumoService resumo;
    private final Executor executor;

    private final AtomicBoolean pararSolicitado = new AtomicBoolean(false);
    private volatile boolean executando = false;

    public CargaService(CatalogoRepository catalogo, CargaRepository carga, DownloadService download,
                        CsvIngestaoService csv, BuIngestaoService bu,
                        LogUrnaService logs, DimensaoService dimensao,
                        ResumoService resumo, @Qualifier("cargaExecutor") Executor executor) {
        this.catalogo = catalogo;
        this.carga = carga;
        this.download = download;
        this.csv = csv;
        this.bu = bu;
        this.logs = logs;
        this.dimensao = dimensao;
        this.resumo = resumo;
        this.executor = executor;
    }

    /**
     * Inicia (ou retoma) a carga em background e devolve o id da execucao.
     * Arquivos ja ingeridos ficam de fora, entao retomar e apenas iniciar de
     * novo. Alem do guard em memoria, um indice unico no banco impede
     * execucoes simultaneas em mais de uma instancia da aplicacao.
     */
    public synchronized long iniciar(int ano) {
        if (executando) {
            throw new IllegalStateException("ja existe uma carga em execucao");
        }
        List<ArquivoCatalogo> pendentes = catalogo.listarPendentes(ano).stream()
                .sorted(Comparator.comparing(ArquivoCatalogo::camada))
                .toList();
        long execucao = carga.criarExecucao(ano, pendentes.size());
        executando = true;
        pararSolicitado.set(false);
        log.info("carga iniciada: execucao={} ano={} arquivos pendentes={}", execucao, ano, pendentes.size());
        executor.execute(() -> executar(execucao, ano, pendentes));
        return execucao;
    }

    private void executar(long execucao, int ano, List<ArquivoCatalogo> pendentes) {
        String estadoFinal = CONCLUIDA_COM_ERROS;
        try {
            String estadoArquivos = carregarArquivos(execucao, ano, pendentes);
            if (CONCLUIDA.equals(estadoArquivos)) {
                log.info("reconstruindo dimensoes e resumos da eleicao {} (execucao {})", ano, execucao);
                dimensao.reconstruir(ano);
                resumo.atualizar();
            }
            estadoFinal = estadoArquivos;
        } catch (Throwable t) {
            log.error("falha nao tratada na carga (execucao {})", execucao, t);
        } finally {
            carga.encerrarExecucao(execucao, estadoFinal);
            executando = false;
            log.info("carga encerrada: execucao={} estado={}", execucao, estadoFinal);
        }
    }

    private String carregarArquivos(long execucao, int ano, List<ArquivoCatalogo> pendentes) {
        int concluidos = 0;
        for (ArquivoCatalogo arquivo : pendentes) {
            if (pararSolicitado.get()) {
                log.info("carga parada a pedido (execucao {})", execucao);
                return PARADA;
            }
            if (carregarArquivo(execucao, ano, arquivo)) {
                concluidos++;
                carga.registrarProgresso(execucao, concluidos);
                log.info("arquivo concluido: {} [{}] ({}/{} da execucao {})",
                        arquivo.nome(), arquivo.camadaCodigo(), concluidos, pendentes.size(), execucao);
            }
        }
        if (pararSolicitado.get() && concluidos < pendentes.size()) {
            return PARADA;
        }
        return concluidos == pendentes.size() ? CONCLUIDA : CONCLUIDA_COM_ERROS;
    }

    /** Baixa e ingere um arquivo; em falha, registra o erro e devolve false para a carga seguir. */
    private boolean carregarArquivo(long execucao, int ano, ArquivoCatalogo arquivo) {
        try {
            if (arquivo.camada() == Camada.TRANSMITIDOS) {
                // lidos direto no TSE, sem baixar o pacote
                if (!logs.ingerir(arquivo, ano, pararSolicitado::get)) {
                    return false;
                }
                catalogo.registrarIngerido(arquivo.id());
                carga.checkpoint(execucao, arquivo.id(), 1, "{\"estado\":\"INGERIDO\"}");
                return true;
            }
            if (!download.garantirBaixado(arquivo)) {
                return false; // o motivo ja foi registrado pelo DownloadService
            }
            ArquivoCatalogo baixado = catalogo.listarPorArquivoId(arquivo.id()).getFirst();
            log.info("ingestando arquivo {} [{}]", baixado.nome(), baixado.camadaCodigo());
            ingerir(baixado);
            catalogo.registrarIngerido(baixado.id());
            carga.checkpoint(execucao, baixado.id(), 1, "{\"estado\":\"INGERIDO\"}");
            download.descartarSeConfigurado(baixado);
            return true;
        } catch (Exception e) {
            log.error("falha ao processar arquivo {} [{}]", arquivo.nome(), arquivo.camadaCodigo(), e);
            catalogo.registrarErro(arquivo.id(), e.getClass().getSimpleName() + ": " + e.getMessage());
            return false;
        }
    }

    private void ingerir(ArquivoCatalogo arquivo) throws Exception {
        try (InputStream in = Files.newInputStream(Path.of(arquivo.arquivoLocal()))) {
            switch (arquivo.camada()) {
                case CSV, CORRESPONDENCIA -> csv.ingestarZipCsv(arquivo, in);
                case BU -> bu.ingestarZipBweb(arquivo, in);
                case TRANSMITIDOS, LOG -> throw new IllegalStateException("camada sem ingestor: " + arquivo.camada());
            }
        }
    }

    public void parar() {
        pararSolicitado.set(true);
        log.info("parada cooperativa solicitada: a carga sera interrompida no proximo arquivo ou lote de logs");
    }

    public Map<String, Object> status() {
        return Map.of(
                "executando", executando,
                "execucoes", carga.resumoExecucoes(10),
                "inventario", catalogo.resumoInventario(),
                "rejeitados", carga.resumoRejeitados(20));
    }

    public Map<String, Object> detalheExecucao(long execucaoId) {
        return carga.detalheExecucao(execucaoId);
    }

    /** Apaga todos os dados carregados, inclusive o inventario. */
    public synchronized void reiniciar() {
        if (executando) {
            throw new IllegalStateException("nao e possivel reiniciar com carga em execucao");
        }
        carga.apagarTudo();
        log.warn("reinicializacao executada: todos os dados carregados foram apagados");
    }
}
