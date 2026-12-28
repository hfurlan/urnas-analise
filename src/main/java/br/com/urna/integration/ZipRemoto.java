package br.com.urna.integration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Le entradas avulsas de um zip publicado por HTTP, sem baixar o pacote: o
 * diretorio central fica no fim do arquivo e diz onde cada entrada comeca, e
 * cada pedaco vem por requisicao Range. Suporta zip64 (pacotes com mais de 4 GB).
 */
public final class ZipRemoto {

    /** posicao = inicio do cabecalho local; tamanho = bytes comprimidos. */
    public record Entrada(String nome, long posicao, long tamanho, long tamanhoOriginal, long crc, int metodo) {
    }

    private static final int TENTATIVAS = 4;
    private static final int FIM_MAXIMO = 65_557 + 20; // comentario maximo + localizador zip64
    private static final long U32 = 0xFFFFFFFFL;
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(20))
            .build();

    private final URI uri;

    public ZipRemoto(String url) {
        this.uri = URI.create(url);
    }

    public List<Entrada> listar() throws IOException, InterruptedException {
        HttpResponse<byte[]> resposta = pedir("bytes=-" + FIM_MAXIMO);
        ByteBuffer fim = le(resposta.body());
        String faixa = resposta.headers().firstValue("Content-Range").orElseThrow(
                () -> new IOException("resposta sem Content-Range: " + uri));
        long tamanhoZip = Long.parseLong(faixa.substring(faixa.indexOf('/') + 1));

        int eocd = fim.capacity() - 22;
        while (eocd >= 0 && fim.getInt(eocd) != 0x06054b50) {
            eocd--;
        }
        if (eocd < 0) {
            throw new IOException("nao e um zip: " + uri);
        }
        long tamanho = fim.getInt(eocd + 12) & U32;
        long posicao = fim.getInt(eocd + 16) & U32;
        if (eocd >= 20 && fim.getInt(eocd - 20) == 0x07064b50) {
            long fim64 = fim.getLong(eocd - 20 + 8);
            ByteBuffer z = le(ler(fim64, 56));
            tamanho = z.getLong(40);
            posicao = z.getLong(48);
        }
        if (posicao + tamanho > tamanhoZip) {
            throw new IOException("diretorio central fora do arquivo: " + uri);
        }
        return diretorio(le(ler(posicao, Math.toIntExact(tamanho))));
    }

    private static List<Entrada> diretorio(ByteBuffer d) throws IOException {
        List<Entrada> entradas = new ArrayList<>();
        int p = 0;
        while (p + 46 <= d.capacity() && d.getInt(p) == 0x02014b50) {
            int metodo = d.getShort(p + 10) & 0xFFFF;
            long crc = d.getInt(p + 16) & U32;
            long comprimido = d.getInt(p + 20) & U32;
            long original = d.getInt(p + 24) & U32;
            int nome = d.getShort(p + 28) & 0xFFFF;
            int extra = d.getShort(p + 30) & 0xFFFF;
            int comentario = d.getShort(p + 32) & 0xFFFF;
            long local = d.getInt(p + 42) & U32;

            int x = p + 46 + nome;
            int fimExtra = x + extra;
            while (x + 4 <= fimExtra) {
                int id = d.getShort(x) & 0xFFFF;
                int n = d.getShort(x + 2) & 0xFFFF;
                if (id == 1) { // zip64: so traz os campos que estouraram, nesta ordem
                    int c = x + 4;
                    if (original == U32) {
                        original = d.getLong(c);
                        c += 8;
                    }
                    if (comprimido == U32) {
                        comprimido = d.getLong(c);
                        c += 8;
                    }
                    if (local == U32) {
                        local = d.getLong(c);
                    }
                }
                x += 4 + n;
            }
            entradas.add(new Entrada(new String(d.array(), p + 46, nome, StandardCharsets.UTF_8),
                    local, comprimido, original, crc, metodo));
            p = fimExtra + comentario;
        }
        if (p != d.capacity()) {
            throw new IOException("diretorio central truncado ou invalido na posicao " + p);
        }
        return entradas;
    }

    /** Conteudo descompactado da entrada, com CRC conferido. */
    public byte[] conteudo(Entrada e) throws IOException, InterruptedException {
        // o tamanho do cabecalho local so se conhece ao le-lo; a folga evita um segundo pedido
        int folga = 30 + e.nome().length() + 256;
        byte[] bruto = ler(e.posicao(), Math.toIntExact(e.tamanho() + folga));
        ByteBuffer b = le(bruto);
        if (bruto.length < 30 || b.getInt(0) != 0x04034b50) {
            throw new IOException("cabecalho local invalido: " + e.nome());
        }
        int inicio = 30 + (b.getShort(26) & 0xFFFF) + (b.getShort(28) & 0xFFFF);
        int tamanho = (int) e.tamanho();
        if (inicio + tamanho > bruto.length) {
            bruto = ler(e.posicao() + inicio, tamanho);
            inicio = 0;
        }
        byte[] dados;
        if (e.metodo() == 0) {
            dados = java.util.Arrays.copyOfRange(bruto, inicio, inicio + tamanho);
        } else if (e.metodo() == 8) {
            dados = inflar(bruto, inicio, tamanho, e.nome());
        } else {
            throw new IOException("metodo de compressao " + e.metodo() + " nao suportado: " + e.nome());
        }
        CRC32 crc = new CRC32();
        crc.update(dados);
        if (crc.getValue() != e.crc()) {
            throw new IOException("CRC divergente: " + e.nome());
        }
        return dados;
    }

    private static byte[] inflar(byte[] bruto, int inicio, int tamanho, String nome) throws IOException {
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(bruto, inicio, tamanho);
            ByteArrayOutputStream saida = new ByteArrayOutputStream(Math.max(tamanho * 2, 1024));
            byte[] bloco = new byte[32 * 1024];
            while (!inflater.finished()) {
                int n = inflater.inflate(bloco);
                if (n == 0 && !inflater.finished()) {
                    throw new IOException("entrada truncada: " + nome);
                }
                saida.write(bloco, 0, n);
            }
            return saida.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("entrada corrompida: " + nome, e);
        } finally {
            inflater.end();
        }
    }

    private byte[] ler(long posicao, int tamanho) throws IOException, InterruptedException {
        return tamanho == 0 ? new byte[0] : pedir("bytes=" + posicao + "-" + (posicao + tamanho - 1)).body();
    }

    private HttpResponse<byte[]> pedir(String faixa) throws IOException, InterruptedException {
        IOException falha = null;
        for (int tentativa = 1; tentativa <= TENTATIVAS; tentativa++) {
            if (tentativa > 1) {
                Thread.sleep(1000L << tentativa);
            }
            try {
                HttpResponse<byte[]> r = HTTP.send(HttpRequest.newBuilder(uri).header("Range", faixa)
                        .timeout(Duration.ofMinutes(3)).build(), HttpResponse.BodyHandlers.ofByteArray());
                if (r.statusCode() == 206) {
                    return r;
                }
                falha = new IOException("HTTP " + r.statusCode() + " para " + faixa + " de " + uri);
                if (r.statusCode() < 500 && r.statusCode() != 429) {
                    break; // inclusive 200: o servidor ignorou o Range
                }
            } catch (IOException e) {
                falha = e;
            }
        }
        throw falha;
    }

    private static ByteBuffer le(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }
}
