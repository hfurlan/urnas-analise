package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.integration.ZipRemoto;
import br.com.urna.integration.ZipRemoto.Entrada;
import br.com.urna.repository.CargaRepository;
import br.com.urna.repository.LogUrnaRepository;
import br.com.urna.repository.LogUrnaRepository.Referencia;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Logs das urnas, lidos direto do pacote transmitido publicado pelo TSE. Busca
 * so as entradas -log.jez (cerca de metade do pacote), grava o resumo de cada
 * urna e guarda a posicao do original para releitura sob demanda.
 */
@Service
public class LogUrnaService {

    private static final Logger log = LoggerFactory.getLogger(LogUrnaService.class);

    // o + pleito(5) + uf(2) + municipio(5) + zona(4) + secao(4)
    private static final Pattern NOME = Pattern.compile("(?:.*/)?(o\\d{5}([a-z]{2})(\\d{5})(\\d{4})(\\d{4}))-log\\.jez");
    private static final String ARQUIVO_LOG = "logd.dat";
    private static final Pattern TITULO_ELEITOR = Pattern.compile("\\b\\d{10,13}\\b");
    private static final int LOTE = 200;
    private static final int LEITURAS_SIMULTANEAS = 10;

    /** Log extraido do .jez; anteriores = .jez aninhados, de antes de uma troca de urna ou midia. */
    private record Conteudo(String texto, int anteriores) {
    }

    /** Uma urna lida do pacote, pronta para gravar. */
    public record UrnaLida(String uf, int municipio, int zona, int secao, ResumoLogUrna resumo,
                           int anteriores, Entrada log, Entrada bu, Entrada rdv) {
    }

    private final LogUrnaRepository repositorio;
    private final CargaRepository carga;

    public LogUrnaService(LogUrnaRepository repositorio, CargaRepository carga) {
        this.repositorio = repositorio;
        this.carga = carga;
    }

    /**
     * Retoma de onde parou: urnas ja gravadas do mesmo arquivo sao puladas.
     *
     * @return false se a parada foi solicitada antes do fim
     */
    public boolean ingerir(ArquivoCatalogo arquivo, int ano, BooleanSupplier parar) throws Exception {
        LocalDate votacao = dataVotacao(ano, arquivo.turno());
        ZipRemoto zip = new ZipRemoto(arquivo.url());
        Map<String, Entrada> entradas = new HashMap<>();
        List<Entrada> logs = new ArrayList<>();
        for (Entrada e : zip.listar()) {
            entradas.put(e.nome(), e);
            if (NOME.matcher(e.nome()).matches()) {
                logs.add(e);
            }
        }
        int total = logs.size();
        Set<String> gravadas = repositorio.entradasGravadas(arquivo.id());
        logs.removeIf(e -> gravadas.contains(e.nome()));
        log.info("{}: {} logs de urna, {} ja gravados", arquivo.nome(), total, total - logs.size());

        int falhas = 0;
        try (ExecutorService leitores = Executors.newFixedThreadPool(LEITURAS_SIMULTANEAS)) {
            for (int i = 0; i < logs.size(); i += LOTE) {
                if (parar.getAsBoolean()) {
                    return false;
                }
                List<Entrada> lote = logs.subList(i, Math.min(i + LOTE, logs.size()));
                List<Future<UrnaLida>> leituras = lote.stream()
                        .map(e -> leitores.submit(() -> lerUrna(zip, e, entradas, votacao)))
                        .toList();
                List<UrnaLida> lidas = new ArrayList<>(lote.size());
                for (int j = 0; j < lote.size(); j++) {
                    try {
                        lidas.add(leituras.get(j).get());
                    } catch (ExecutionException e) {
                        falhas++;
                        carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "log-ilegivel",
                                lote.get(j).nome() + " :: " + e.getCause(), 1);
                    }
                }
                repositorio.gravar(arquivo.id(), arquivo.turno(), lidas);
                if ((i / LOTE) % 25 == 24) {
                    log.info("{}: {}/{} logs", arquivo.nome(), total - logs.size() + i + lote.size(), total);
                }
            }
        }
        if (falhas > 0) {
            throw new IOException(falhas + " logs nao puderam ser lidos; iniciar de novo tenta so os que faltam");
        }
        return true;
    }

    private static UrnaLida lerUrna(ZipRemoto zip, Entrada e, Map<String, Entrada> entradas,
                                    LocalDate votacao) throws Exception {
        Matcher m = NOME.matcher(e.nome());
        if (!m.matches()) {
            throw new IOException("nome inesperado: " + e.nome());
        }
        Conteudo conteudo = extrair(zip.conteudo(e));
        String prefixo = e.nome().substring(0, e.nome().length() - "-log.jez".length());
        return new UrnaLida(m.group(2).toUpperCase(), Integer.parseInt(m.group(3)),
                Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)),
                ResumoLogUrna.ler(conteudo.texto(), votacao), conteudo.anteriores(), e,
                entradas.get(prefixo + "-bu.dat"), entradas.get(prefixo + "-rdv.dat"));
    }

    private static Conteudo extrair(byte[] jez) throws IOException {
        List<String> textos = new ArrayList<>();
        extrair(jez, textos);
        if (textos.isEmpty()) {
            throw new IOException("sem " + ARQUIVO_LOG);
        }
        return new Conteudo(textos.size() == 1 ? textos.getFirst() : juntar(textos), textos.size() - 1);
    }

    private static void extrair(byte[] jez, List<String> textos) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jez))) {
            ZipEntry entrada;
            while ((entrada = zip.getNextEntry()) != null) {
                if (entrada.getName().equals(ARQUIVO_LOG)) {
                    textos.add(new String(zip.readAllBytes(), StandardCharsets.ISO_8859_1));
                } else if (entrada.getName().endsWith(".jez")) {
                    extrair(zip.readAllBytes(), textos);
                }
            }
        }
    }

    /**
     * Quando a urna e trocada durante a votacao, os votos da primeira so estao no
     * log dela, aninhado. Junta tudo em ordem de horario, sem repetir as linhas
     * (que trazem hash) presentes em mais de um log.
     */
    private static String juntar(List<String> textos) {
        Set<String> linhas = new LinkedHashSet<>();
        textos.forEach(t -> t.lines().filter(l -> l.length() > 19).forEach(linhas::add));
        return linhas.stream()
                .sorted(Comparator.comparing((String l) -> l.substring(6, 10) + l.substring(3, 5)
                        + l.substring(0, 2) + l.substring(10, 19)))
                .collect(Collectors.joining("\n"));
    }

    /** Primeiro e ultimo domingo de outubro (Constituicao, art. 77). */
    static LocalDate dataVotacao(int ano, int turno) {
        LocalDate outubro = LocalDate.of(ano, 10, 1);
        return outubro.with(turno == 1 ? TemporalAdjusters.firstInMonth(DayOfWeek.SUNDAY)
                : TemporalAdjusters.lastInMonth(DayOfWeek.SUNDAY));
    }

    /** Rele no TSE o log original de uma urna, com os titulos de eleitor mascarados. */
    public Optional<String> original(String uf, int municipio, int zona, int secao, int turno) throws Exception {
        Optional<Referencia> referencia = repositorio.referencia(uf, municipio, zona, secao, turno);
        if (referencia.isEmpty()) {
            return Optional.empty();
        }
        Referencia r = referencia.get();
        byte[] jez = new ZipRemoto(r.url()).conteudo(
                new Entrada(r.entrada(), r.posicao(), r.tamanho(), 0, r.crc(), 8));
        return Optional.of(TITULO_ELEITOR.matcher(extrair(jez).texto()).replaceAll("************"));
    }
}
