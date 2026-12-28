package br.com.urna.repository;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.domain.Camada;
import br.com.urna.domain.EstadoArquivo;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CatalogoRepository {

    private final JdbcTemplate jdbc;

    public CatalogoRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void upsertRecurso(int ano, String resourceId, String dataset, String nome, String url,
                              Camada camada, String tipo, String uf, Integer turno, String checksumUrl) {
        jdbc.update("""
                insert into carga_arquivo (resource_id, dataset, nome, url, checksum_url, camada, tipo,
                                           uf, turno, estado, ano)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'DESCOBERTO', ?)
                on conflict (resource_id) do update set
                    dataset = excluded.dataset,
                    nome = excluded.nome,
                    url = excluded.url,
                    checksum_url = excluded.checksum_url,
                    camada = excluded.camada,
                    tipo = excluded.tipo,
                    uf = excluded.uf,
                    turno = excluded.turno,
                    atualizado_em = now()
                """,
                resourceId, dataset, nome, url, checksumUrl, camada.codigo(), tipo, uf, turno, ano);
    }

    /** Recursos do ano ainda nao ingeridos (ignora checksums soltos e tipos fora de carga). */
    public List<ArquivoCatalogo> listarPendentes(int ano) {
        return jdbc.query("""
                select id, resource_id, dataset, nome, url,
                       coalesce(checksum_url, url || '.sha512') as checksum_url,
                       camada, tipo, uf, turno, estado, arquivo_local
                from carga_arquivo
                where ano = ? and estado <> 'INGERIDO' and tipo not in ('checksum', 'outro')
                order by uf nulls last, id
                """, this::mapear, ano);
    }

    public List<ArquivoCatalogo> listarPorEstado(EstadoArquivo estado) {
        return jdbc.query("""
                select id, resource_id, dataset, nome, url,
                       coalesce(checksum_url, url || '.sha512') as checksum_url,
                       camada, tipo, uf, turno, estado, arquivo_local
                from carga_arquivo where estado = ? order by id
                """, this::mapear, estado.name());
    }

    public List<ArquivoCatalogo> listarPorArquivoId(long arquivoId) {
        return jdbc.query("""
                select id, resource_id, dataset, nome, url,
                       coalesce(checksum_url, url || '.sha512') as checksum_url,
                       camada, tipo, uf, turno, estado, arquivo_local
                from carga_arquivo where id = ?
                """, this::mapear, arquivoId);
    }

    public List<ArquivoCatalogo> listarPorResourceId(String resourceId) {
        return jdbc.query("""
                select id, resource_id, dataset, nome, url,
                       coalesce(checksum_url, url || '.sha512') as checksum_url,
                       camada, tipo, uf, turno, estado, arquivo_local
                from carga_arquivo where resource_id = ?
                """, this::mapear, resourceId);
    }

    public void atualizarEstado(long id, EstadoArquivo estado) {
        jdbc.update("update carga_arquivo set estado = ?, atualizado_em = now() where id = ?", estado.name(), id);
    }

    public void registrarErro(long id, String erro) {
        jdbc.update("update carga_arquivo set estado = 'ERRO', erro = ?, atualizado_em = now() where id = ?",
                truncar(erro), id);
    }

    public void registrarBaixado(long id, long bytes, String checksum, String arquivoLocal) {
        jdbc.update("""
                update carga_arquivo set estado = 'BAIXADO', bytes = ?, checksum_sha512 = ?,
                        arquivo_local = ?, erro = null, atualizado_em = now() where id = ?
                """, bytes, checksum, arquivoLocal, id);
    }

    public void limparErro(long id) {
        jdbc.update("update carga_arquivo set erro = null where id = ?", id);
    }

    public void registrarIngerido(long id) {
        jdbc.update("update carga_arquivo set estado = 'INGERIDO', atualizado_em = now() where id = ?", id);
    }

    public List<java.util.Map<String, Object>> resumoInventario() {
        return jdbc.queryForList("""
                select camada, estado, count(*) as arquivos, coalesce(sum(bytes), 0) as bytes
                from carga_arquivo group by camada, estado order by camada, estado
                """);
    }

    private ArquivoCatalogo mapear(ResultSet rs, int rowNum) throws SQLException {
        String camadaCodigo = rs.getString("camada");
        String estadoTexto = rs.getString("estado");
        Integer turno = rs.getObject("turno") == null ? null : ((Number) rs.getObject("turno")).intValue();
        return new ArquivoCatalogo(
                rs.getLong("id"),
                rs.getString("resource_id"),
                rs.getString("dataset"),
                rs.getString("nome"),
                rs.getString("url"),
                rs.getString("checksum_url"),
                camadaCodigo == null ? null : Camada.fromCodigo(camadaCodigo),
                rs.getString("tipo"),
                rs.getString("uf"),
                turno,
                estadoTexto == null ? null : EstadoArquivo.valueOf(estadoTexto),
                rs.getString("arquivo_local"));
    }

    private static String truncar(String texto) {
        if (texto == null) {
            return null;
        }
        return texto.length() > 4000 ? texto.substring(0, 4000) : texto;
    }
}
