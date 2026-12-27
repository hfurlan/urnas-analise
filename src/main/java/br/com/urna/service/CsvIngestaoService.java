package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.BrutoRepository;
import br.com.urna.repository.CargaRepository;
import java.io.InputStream;
import java.util.ArrayList;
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

    private final BrutoRepository bruto;
    private final CargaRepository carga;

    public CsvIngestaoService(BrutoRepository bruto, CargaRepository carga) {
        this.bruto = bruto;
        this.carga = carga;
    }

    /** Processa um zip de CSVs (tipo vem de carga_arquivo), substituindo os dados anteriores do arquivo. */
    public void ingestarZipCsv(ArquivoCatalogo arquivo, InputStream zipStream) throws Exception {
        CsvTabela.Espec espec = CsvTabela.especPara(arquivo.tipo());
        if (espec == null) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(),
                    "tipo-sem-espec:" + arquivo.tipo(), null, 1);
            return;
        }
        bruto.limparPorArquivo(espec.tabela(), arquivo.id());
        int entradas = 0;
        long linhas = 0;
        try (ZipInputStream zip = new ZipInputStream(zipStream)) {
            ZipEntry entrada;
            while ((entrada = zip.getNextEntry()) != null) {
                String nome = entrada.getName().toLowerCase(Locale.ROOT);
                if (entrada.isDirectory() || !nome.endsWith(".csv")) {
                    continue; // leia-me e demais arquivos ficam fora da ingestao
                }
                if (nome.endsWith("_brasil.csv")) {
                    continue; // repete todas as linhas dos CSVs por UF do mesmo zip
                }
                linhas += ingestarEntradaCsv(arquivo, espec, zip);
                entradas++;
            }
        }
        carga.metadado(arquivo.id(), "resumo_ingestao", "entradas_csv",
                "{\"entradas\":" + entradas + ",\"linhas\":" + linhas + "}");
        if (entradas == 0) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "zip-sem-csv", null, 1);
        }
    }

    private long ingestarEntradaCsv(ArquivoCatalogo arquivo, CsvTabela.Espec espec, InputStream entrada)
            throws Exception {
        LeitorCsv leitor = new LeitorCsv(entrada);
        if (leitor.cabecalho() == null) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "arquivo-vazio", null, 1);
            return 0;
        }
        carga.metadado(arquivo.id(), "cabecalho_csv", espec.tabela(), jsonArray(leitor.cabecalho()));
        return bruto.copiar(espec.tabela(), espec.colunas(), () -> {
            CsvTabela.Linha linha = leitor.proxima();
            return linha == null ? null : espec.mapper().mapear(arquivo.id(), linha);
        });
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

    static String jsonArray(String[] valores) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < valores.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(CsvTabelaPayload.textoJson(valores[i]));
        }
        return sb.append(']').toString();
    }
}
