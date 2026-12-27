package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.domain.Camada;
import br.com.urna.domain.EstadoArquivo;
import br.com.urna.repository.CargaRepository;
import br.com.urna.repository.CatalogoRepository;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Orquestracao da carga por camadas: catalogo -> download retomavel ->
 * ingestor especifico -> checkpoint/estado, com parada cooperativa e
 * reconstrucao de dimensoes/sumarios ao fim.
 */
@Service
public class OrquestracaoService {

    private final CatalogoRepository catalogo;
    private final CargaRepository carga;
    private final DownloadService download;
    private final CsvIngestaoService csv;
    private final BuIngestaoService bu;
    private final TransmitidosIngestaoService transmitidos;
    private final DimensaoService dimensao;
    private final ResumoService resumo;
    private final CargaDisparador disparador;

    private final AtomicBoolean pararSolicitado = new AtomicBoolean(false);
    private volatile boolean executando = false;

    private final List<String> ordemCamadas;

    public OrquestracaoService(CatalogoRepository catalogo, CargaRepository carga, DownloadService download,
                              CsvIngestaoService csv, BuIngestaoService bu,
                              TransmitidosIngestaoService transmitidos, DimensaoService dimensao,
                              ResumoService resumo, CargaDisparador disparador,
                              @Value("${urna.ordem-camadas:csv,correspondencia,gedai,bu,transmitidos,rdv-vota,log}")
                              String ordemCamadas) {
        this.catalogo = catalogo;
        this.carga = carga;
        this.download = download;
        this.csv = csv;
        this.bu = bu;
        this.transmitidos = transmitidos;
        this.dimensao = dimensao;
        this.resumo = resumo;
        this.disparador = disparador;
        this.ordemCamadas = List.of(ordemCamadas.split(","));
    }

    /**
     * O insert de carga_execucao no estado EXECUTANDO disputa um indice unico
     * parcial no banco: alem do guard em memoria, duas instancias da aplicacao
     * nao conseguem manter execucoes simultaneas.
     */
    public synchronized long iniciar(int ano, List<Integer> turnos, List<String> camadas,
                                    List<String> ufs) {
        if (executando) {
            throw new IllegalStateException("ja existe uma carga em execucao");
        }
        List<String> camadasFinais = camadas == null || camadas.isEmpty()
                ? ordemCamadas : camadas;
        String turnosTexto = turnos == null ? "" : turnos.toString();
        List<ArquivoCatalogo> arquivos = catalogo.listarExecutaveis(ano, camadasFinais, ufs);
        long execucao = carga.criarExecucao(ano, turnosTexto,
                String.join(",", camadasFinais), ufs == null ? null : String.join(",", ufs),
                arquivos.size());
        executando = true;
        pararSolicitado.set(false);
        disparador.disparar(() -> executar(execucao, ano, turnos, ufs, arquivos));
        return execucao;
    }

    private void executar(long execucao, int ano, List<Integer> turnos, List<String> ufs,
                        List<ArquivoCatalogo> arquivos) {
        int concluidos = 0;
        String estadoFinal = "CONCLUIDA";
        try {
            for (String camada : ordemCamadas) {
                if (pararSolicitado.get()) {
                    estadoFinal = "PARADA";
                    break;
                }
                for (ArquivoCatalogo arquivo : arquivos) {
                    if (pararSolicitado.get()) {
                        estadoFinal = "PARADA";
                        break;
                    }
                    if (!arquivo.camadaCodigo().equals(camada)) {
                        continue;
                    }
                    if (aplicarTurno(turnos, arquivo)) {
                        continue;
                    }
                    try {
                        processar(arquivo, execucao);
                        concluidos++;
                        carga.registrarProgresso(execucao, concluidos);
                        carga.checkpoint(execucao, arquivo.id(), 1, "{\"estado\":\"INGERIDO\"}");
                    } catch (Exception e) {
                        estadoFinal = "CONCLUIDA_COM_ERROS";
                        catalogo.registrarErro(arquivo.id(), e.getClass().getSimpleName()
                                + ": " + e.getMessage());
                    }
                }
                if ("PARADA".equals(estadoFinal)) {
                    break;
                }
            }
            if ("CONCLUIDA".equals(estadoFinal)) {
                dimensao.reconstruir(ano);
                resumo.atualizar();
            }
        } finally {
            carga.encerrarExecucao(execucao, estadoFinal);
            executando = false;
        }
    }

    private boolean aplicarTurno(List<Integer> turnos, ArquivoCatalogo arquivo) {
        return turnos != null && !turnos.isEmpty()
                && arquivo.turno() != null && !turnos.contains(arquivo.turno());
    }

    private void processar(ArquivoCatalogo arquivo, long execucao) throws Exception {
        ArquivoCatalogo atual = arquivo;
        if (!download.garantirBaixado(atual)) {
            throw new IllegalStateException("arquivo indisponivel para ingestao");
        }
        atual = catalogo.listarPorArquivoId(arquivo.id()).getFirst();
        if (atual.estado() == EstadoArquivo.INGERIDO) {
            return; // ja concluido em execucao anterior: retomada pula
        }
        Path local = Path.of(atual.arquivoLocal());
        try (InputStream in = Files.newInputStream(local)) {
            Camada camada = atual.camada();
            switch (camada) {
                case CSV, CORRESPONDENCIA, GEDAI, RDV_VOTA, LOG -> csv.ingestarZipCsv(atual, in);
                case BU -> bu.ingestarZipBweb(atual, in);
                case TRANSMITIDOS -> transmitidos.ingestarZip(atual, in);
                default -> throw new IllegalStateException("camada sem ingestor: " + camada);
            }
        }
        catalogo.registrarIngerido(atual.id());
        download.descartarSeConfigurado(atual);
    }

    public void parar() {
        pararSolicitado.set(true);
    }

    public void retomar(int ano, List<Integer> turnos, List<String> camadas, List<String> ufs) {
        // Retomada e um novo inicio: os arquivos INGERIDO sao pulados em
        // processar, os BAIXADO reutilizam o zip local quando existe e os
        // ERRO (ex.: marca d'agua de disco) voltam a ser tentados.
        iniciar(ano, turnos, camadas, ufs);
    }

    public Map<String, Object> status() {
        Map<String, Object> resposta = new HashMap<>();
        resposta.put("executando", executando);
        resposta.put("execucoes", carga.resumoExecucoes(10));
        resposta.put("inventario", catalogo.resumoInventario());
        resposta.put("rejeitados", carga.resumoRejeitados(20));
        return resposta;
    }

    public Map<String, Object> detalheExecucao(long execucaoId) {
        return carga.detalheExecucao(execucaoId);
    }

    public Map<String, Object> reiniciar(boolean confirmar, String escopo, String camada, int ano) {
        if (!confirmar) {
            throw new IllegalArgumentException("reinicializacao exige confirmar=true");
        }
        if (executando) {
            throw new IllegalStateException("nao e possivel reiniciar com carga em execucao");
        }
        if ("camada".equalsIgnoreCase(escopo)) {
            if (camada == null) {
                throw new IllegalArgumentException("escopo=camada exige camada informada");
            }
            carga.reiniciarCamada(Camada.fromCodigo(camada).codigo(), ano);
        } else if ("eleicao".equalsIgnoreCase(escopo)) {
            carga.reiniciarEleicao(ano);
        } else {
            throw new IllegalArgumentException("escopo deve ser 'camada' ou 'eleicao'");
        }
        Map<String, Object> resposta = new HashMap<>();
        resposta.put("reiniciado", true);
        resposta.put("escopo", escopo);
        resposta.put("camada", camada);
        resposta.put("ano", ano);
        return resposta;
    }

    public List<String> camadasOrdenadas() {
        return new ArrayList<>(ordemCamadas);
    }
}
