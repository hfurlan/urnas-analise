package br.com.urna.service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Leitura em streaming de um CSV do TSE. O encoding e resolvido linha a linha:
 * UTF-8 quando a linha e UTF-8 valido, senao Windows-1252 (superconjunto do
 * Latin-1 usado pelo TSE). Uma amostra inicial nao basta, pois o cabecalho e
 * as primeiras linhas podem ser puro ASCII.
 */
final class LeitorCsv {

    private static final Charset LEGADO = Charset.forName("windows-1252");

    private final BufferedReader leitor;
    private final String[] cabecalho;
    private final Map<String, Integer> indices;

    /** O stream nao e fechado: costuma ser uma entrada de zip ainda em leitura. */
    LeitorCsv(InputStream entrada) {
        // Latin-1 preserva os bytes 1:1 ate a decodificacao de cada linha
        this.leitor = new BufferedReader(new InputStreamReader(entrada, StandardCharsets.ISO_8859_1), 1 << 16);
        String primeira = lerTexto();
        this.cabecalho = primeira == null ? null : CsvIngestaoService.dividirLinha(primeira.replace("\uFEFF", ""));
        this.indices = cabecalho == null ? Map.of() : CsvTabela.Linha.indexar(cabecalho);
    }

    /** Nomes das colunas, ou null quando o arquivo esta vazio. */
    String[] cabecalho() {
        return cabecalho;
    }

    /** Proxima linha nao vazia, ou null no fim. Falha de leitura interrompe a ingestao. */
    CsvTabela.Linha proxima() {
        String texto;
        while ((texto = lerTexto()) != null) {
            if (texto.isBlank()) {
                continue;
            }
            String[] valores = CsvIngestaoService.dividirLinha(texto);
            if (valores.length <= cabecalho.length + 2) { // acima disso a linha esta corrompida
                return new CsvTabela.Linha(indices, valores);
            }
        }
        return null;
    }

    private String lerTexto() {
        try {
            String linha = leitor.readLine();
            return linha == null ? null : decodificar(linha);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String decodificar(String latin1) {
        if (latin1.chars().allMatch(c -> c < 0x80)) {
            return latin1;
        }
        byte[] bytes = latin1.getBytes(StandardCharsets.ISO_8859_1);
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, LEGADO);
        }
    }
}
