package br.com.urna.repository;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.postgresql.copy.CopyManager;
import org.postgresql.PGConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Escrita em lote via COPY e limpeza idempotente por arquivo nas tabelas de dados. */
@Repository
public class BrutoRepository {

    private static final int LIMITE_BYTES_CHUNK = 4 * 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final DataSource dataSource;

    public BrutoRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
    }

    /**
     * Copia linhas (valores ja formatados como texto) para a tabela via COPY CSV.
     * Cada linha ja deve ter tantas colunas quanto {@code colunas}; null encerra.
     * Devolve o total de linhas gravadas.
     */
    public long copiar(String tabela, String[] colunas, Supplier<String[]> linhas) throws Exception {
        String sql = "copy " + tabela + " (" + String.join(", ", colunas)
                + ") from stdin with (format csv, header false)";
        StringBuilder buffer = new StringBuilder();
        long total = 0;
        try (Connection con = dataSource.getConnection()) {
            CopyManager copy = con.unwrap(PGConnection.class).getCopyAPI();
            String[] linha;
            while ((linha = linhas.get()) != null) {
                appendLinha(buffer, linha);
                total++;
                if (buffer.length() >= LIMITE_BYTES_CHUNK) {
                    flush(copy, sql, buffer);
                }
            }
            if (!buffer.isEmpty()) {
                flush(copy, sql, buffer);
            }
        }
        return total;
    }

    private void flush(CopyManager copy, String sql, StringBuilder buffer) throws Exception {
        byte[] bytes = buffer.toString().getBytes(StandardCharsets.UTF_8);
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            copy.copyIn(sql, in);
        }
        buffer.setLength(0);
    }

    private void appendLinha(StringBuilder buffer, String[] valores) {
        for (int i = 0; i < valores.length; i++) {
            if (i > 0) {
                buffer.append(',');
            }
            buffer.append(escape(valores[i]));
        }
        buffer.append('\n');
    }

    private String escape(String valor) {
        if (valor == null) {
            return "";
        }
        boolean precisa = valor.indexOf(',') >= 0 || valor.indexOf('"') >= 0
                || valor.indexOf('\n') >= 0 || valor.indexOf('\r') >= 0;
        if (!precisa) {
            return valor;
        }
        return '"' + valor.replace("\"", "\"\"") + '"';
    }

    public void limparPorArquivo(String tabela, long arquivoId) {
        jdbc.update("delete from " + tabela + " where arquivo_id = ?", arquivoId);
    }

    public long contar(String tabela, long arquivoId) {
        Long total = jdbc.queryForObject(
                "select count(*) from " + tabela + " where arquivo_id = ?", Long.class, arquivoId);
        return total == null ? 0L : total;
    }

    public long contarTudo(String tabela) {
        Long total = jdbc.queryForObject("select count(*) from " + tabela, Long.class);
        return total == null ? 0L : total;
    }

    public void executar(String sql, Object... args) {
        jdbc.update(sql, args);
    }
}
