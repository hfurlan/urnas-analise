package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.domain.EstadoArquivo;
import br.com.urna.repository.CatalogoRepository;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Download retomavel: streaming para arquivo .part com rename atomico,
 * verificacao sha512 quando disponivel e bloqueio por marca d'agua de disco.
 */
@Service
public class DownloadService {

    private final CatalogoRepository catalogo;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    private final boolean manterZips;
    private final long marcaAguaBytes;
    private final Path stagingDir;

    public DownloadService(CatalogoRepository catalogo,
                           br.com.urna.config.AppProperties props,
                           @Value("${urna.marca-agua-bytes:10737418240}") long marcaAgua) {
        this.catalogo = catalogo;
        this.manterZips = props.manterZips();
        this.marcaAguaBytes = marcaAgua;
        this.stagingDir = Path.of(props.stagingDir());
    }

    /** Retorna true quando o arquivo esta disponivel localmente para ingestao. */
    public boolean garantirBaixado(ArquivoCatalogo arquivo) throws Exception {
        if (arquivo.arquivoLocal() != null && Files.exists(Path.of(arquivo.arquivoLocal()))) {
            return true;
        }
        if (!temEspacoSuficiente()) {
            catalogo.registrarErro(arquivo.id(), "espaco-em-disco-insuficiente (marca d'agua atingida)");
            return false;
        }
        Path destino = stagingDir.resolve(arquivo.id() + "-" + nomeSeguro(arquivo.nome()));
        Files.createDirectories(stagingDir);
        Path parcial = destino.resolveSibling(destino.getFileName() + ".part");
        catalogo.atualizarEstado(arquivo.id(), EstadoArquivo.BAIXANDO);

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(arquivo.url())).GET();
        if (Files.exists(parcial)) {
            builder.header("Range", "bytes=" + Files.size(parcial) + "-");
        }
        HttpResponse<InputStream> resposta = http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        int status = resposta.statusCode();
        if (status != 200 && status != 206) {
            catalogo.registrarErro(arquivo.id(), "download falhou com HTTP " + status);
            return false;
        }
        try (InputStream corpo = resposta.body(); OutputStream saida = Files.newOutputStream(parcial)) {
            corpo.transferTo(saida);
        }
        String sha512 = sha512Hex(parcial);
        String checksumEsperado = baixarChecksum(arquivo.checksumUrl());
        if (checksumEsperado != null && !checksumEsperado.isBlank()
                && !sha512.equalsIgnoreCase(checksumEsperado.trim())) {
            Files.deleteIfExists(parcial);
            catalogo.registrarErro(arquivo.id(), "checksum sha512 divergente");
            return false;
        }
        Files.move(parcial, destino, StandardCopyOption.REPLACE_EXISTING);
        catalogo.registrarBaixado(arquivo.id(), Files.size(destino), sha512, destino.toString());
        return true;
    }

    public void descartarSeConfigurado(ArquivoCatalogo arquivo) {
        if (manterZips || arquivo.arquivoLocal() == null) {
            return;
        }
        try {
            Files.deleteIfExists(Path.of(arquivo.arquivoLocal()));
        } catch (IOException ignore) {
            // mantem o arquivo se nao for possivel remover agora
        }
    }

    private boolean temEspacoSuficiente() throws IOException {
        Files.createDirectories(stagingDir);
        long livre = Files.getFileStore(stagingDir).getUsableSpace();
        return livre > marcaAguaBytes;
    }

    private String baixarChecksum(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            HttpResponse<String> resposta = http.send(
                    HttpRequest.newBuilder(URI.create(url)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            return resposta.statusCode() == 200 ? resposta.body() : null;
        } catch (Exception ignore) {
            return null;
        }
    }

    private static String sha512Hex(Path arquivo) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-512");
        try (InputStream in = Files.newInputStream(arquivo)) {
            byte[] buffer = new byte[1 << 16];
            int lido;
            while ((lido = in.read(buffer)) > 0) {
                digest.update(buffer, 0, lido);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String nomeSeguro(String nome) {
        String limpo = nome == null ? "arquivo" : nome.replaceAll("[^A-Za-z0-9._-]", "_");
        return limpo.length() > 120 ? limpo.substring(limpo.length() - 120) : limpo;
    }
}
