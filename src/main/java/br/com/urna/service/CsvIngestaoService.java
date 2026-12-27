package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.BrutoRepository;
import br.com.urna.repository.CargaRepository;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.stereotype.Service;

/**
 * Ingestao streaming de CSVs do Repositorio de Dados Eleitorais: le entradas
 * direto do zip, detecta cabecalho/encoding dinamicamente e grava via COPY.
 */
@Service
public class CsvIngestaoService {

    private static final int AMOSTRA_ENCODING = 8 * 1024;

    private final BrutoRepository bruto;
    private final CargaRepository carga;

    public CsvIngestaoService(BrutoRepository bruto, CargaRepository carga) {
        this.bruto = bruto;
        this.carga = carga;
    }

    /** Processa um zip da camada CSV (tipo vem de carga_arquivo). */
    public void ingestarZipCsv(ArquivoCatalogo arquivo, InputStream zipStream) throws Exception {
        int entradas = 0;
        long linhas = 0;
        try (ZipInputStream zip = new ZipInputStream(zipStream)) {
            ZipEntry entrada;
            while ((entrada = zip.getNextEntry()) != null) {
                if (entrada.isDirectory()) {
                    continue;
                }
                String nome = entrada.getName().toLowerCase(Locale.ROOT);
                if (!nome.endsWith(".csv") && !nome.endsWith(".txt")) {
                    continue; // leia-me e demais arquivos ficam fora da ingestao
                }
                if (nome.contains("leiame") || nome.contains("leia-me") || nome.contains("leia_me")) {
                    continue;
                }
                linhas += ingestarEntradaCsv(arquivo, zip);
                entradas++;
            }
        }
        carga.metadado(arquivo.id(), "resumo_ingestao", "entradas_csv",
                "{\"entradas\":" + entradas + ",\"linhas\":" + linhas + "}");
        if (entradas == 0) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "zip-sem-csv", null, 1);
        }
    }

    /** Processa uma unica entrada CSV e devolve o total de linhas gravadas. */
    public long ingestarEntradaCsv(ArquivoCatalogo arquivo, InputStream entradaStream) throws Exception {
        CsvTabela.Espec espec = CsvTabela.especPara(arquivo.tipo());
        if (espec == null) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(),
                    "tipo-sem-espec:" + arquivo.tipo(), null, 1);
            return 0;
        }
        bruto.limparPorArquivo(espec.tabela(), arquivo.id());

        PushbackInputStream pushback = new PushbackInputStream(entradaStream, AMOSTRA_ENCODING);
        Charset charset = detectarCharset(pushback);
        BufferedReader leitor = new BufferedReader(
                new InputStreamReader(pushback, charset), 1 << 16);

        String cabecalhoBruto = leitor.readLine();
        if (cabecalhoBruto == null) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "arquivo-vazio", null, 1);
            return 0;
        }
        String[] cabecalho = dividirLinha(cabecalhoBruto);
        carga.metadado(arquivo.id(), "cabecalho_csv",
                espec.tabela(), jsonArray(cabecalho));

        IteratorLinha iterator = new IteratorLinha(leitor, cabecalho, arquivo.id(), espec);
        bruto.copiar(espec.tabela(), espec.colunas(), iterator);
        return iterator.contagem;
    }

    private Charset detectarCharset(PushbackInputStream entrada) throws IOException {
        byte[] amostra = new byte[AMOSTRA_ENCODING];
        int lido = entrada.read(amostra);
        Charset charset = StandardCharsets.ISO_8859_1;
        if (lido > 0) {
            if ((amostra[0] == (byte) 0xEF) && lido > 2
                    && (amostra[1] == (byte) 0xBB) && (amostra[2] == (byte) 0xBF)) {
                charset = StandardCharsets.UTF_8;
            } else {
                try {
                    byte[] corte = new byte[lido];
                    System.arraycopy(amostra, 0, corte, 0, lido);
                    new String(corte, StandardCharsets.UTF_8);
                    charset = StandardCharsets.UTF_8;
                } catch (Exception ignore) {
                    charset = StandardCharsets.ISO_8859_1;
                }
            }
        }
        if (lido > 0) {
            entrada.unread(amostra, 0, lido);
        }
        return charset;
    }

    /** Divide uma linha CSV por ponto e virgula, respeitando aspas duplas. */
    public static String[] dividirLinha(String linha) {
        List<String> campos = new ArrayList<>();
        StringBuilder atual = new StringBuilder();
        boolean entreAspas = false;
        for (int i = 0; i < linha.length(); i++) {
            char c = linha.charAt(i);
            if (c == '"') {
                entreAspas = !entreAspas;
            } else if (c == ';' && !entreAspas) {
                campos.add(atual.toString());
                atual.setLength(0);
            } else {
                atual.append(c);
            }
        }
        campos.add(atual.toString());
        return campos.toArray(new String[0]);
    }

    private static String jsonArray(String[] valores) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < valores.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(CsvTabelaPayload.textoJson(valores[i]));
        }
        return sb.append(']').toString();
    }

    /** Iterador de linhas que alimenta o COPY em streaming. */
    private static final class IteratorLinha implements Iterator<String[]> {
        private final BufferedReader leitor;
        private final String[] cabecalho;
        private final long arquivoId;
        private final CsvTabela.Espec espec;
        private long contagem;
        private String[] proxima;

        IteratorLinha(BufferedReader leitor, String[] cabecalho, long arquivoId, CsvTabela.Espec espec) {
            this.leitor = leitor;
            this.cabecalho = cabecalho;
            this.arquivoId = arquivoId;
            this.espec = espec;
        }

        private String[] lerProxima() {
            try {
                String linha;
                while ((linha = leitor.readLine()) != null) {
                    if (linha.isBlank()) {
                        continue;
                    }
                    String[] valores = dividirLinha(linha);
                    if (valores.length > cabecalho.length + 2) {
                        continue; // linha obviamente corrompida
                    }
                    return espec.mapper().mapear(arquivoId, new CsvTabela.Linha(cabecalho, valores));
                }
            } catch (IOException ignore) {
                return null;
            }
            return null;
        }

        @Override
        public boolean hasNext() {
            if (proxima == null) {
                proxima = lerProxima();
            }
            return proxima != null;
        }

        @Override
        public String[] next() {
            String[] atual = hasNext() ? proxima : null;
            proxima = null;
            contagem++;
            return atual;
        }
    }
}
