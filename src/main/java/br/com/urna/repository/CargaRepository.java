package br.com.urna.repository;

import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia de execucoes, checkpoints, metadados e rejeitados. */
@Repository
public class CargaRepository {

    private final JdbcTemplate jdbc;

    public CargaRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Cria a execucao no estado EXECUTANDO e devolve o id gerado. O indice
     * unico parcial uq_carga_execucao_unica_ativa garante que o insert falhe
     * quando outra execucao esteja EXECUTANDO, inclusive em outra instancia
     * da aplicacao conectada ao mesmo banco.
     */
    public long criarExecucao(int ano, String turnos, String camadas, String ufs, int totalArquivos) {
        try {
            Long id = jdbc.queryForObject("""
                    insert into carga_execucao (ano, turnos, camadas, ufs, estado, arquivos_totais)
                    values (?, ?, ?, ?, 'EXECUTANDO', ?)
                    returning id
                    """, Long.class, ano, turnos, camadas, ufs, totalArquivos);
            return id == null ? 0L : id;
        } catch (DuplicateKeyException e) {
            throw new IllegalStateException("ja existe uma carga em execucao", e);
        }
    }

    /** Marca como ABORTADA toda execucao que ficou EXECUTANDO sem processo vivo. */
    public int abortarExecucoesOrfas() {
        return jdbc.update("""
                update carga_execucao set estado = 'ABORTADA', atualizado_em = now()
                where estado = 'EXECUTANDO'
                """);
    }

    /** Detalhe de uma execucao pelo id, ou null se inexistente. */
    public Map<String, Object> detalheExecucao(long execucaoId) {
        List<Map<String, Object>> linhas = jdbc.queryForList(
                "select * from carga_execucao where id = ?", execucaoId);
        return linhas.isEmpty() ? null : linhas.getFirst();
    }

    public void encerrarExecucao(long execucaoId, String estado) {
        jdbc.update("update carga_execucao set estado = ?, atualizado_em = now() where id = ?", estado, execucaoId);
    }

    public void registrarProgresso(long execucaoId, int concluidos) {
        jdbc.update("""
                update carga_execucao set arquivos_concluidos = ?, atualizado_em = now() where id = ?
                """, concluidos, execucaoId);
    }

    public void checkpoint(long execucaoId, long arquivoId, long posicao, String contextoJson) {
        jdbc.update("""
                insert into carga_checkpoint (execucao_id, arquivo_id, posicao, contexto)
                values (?, ?, ?, ?::jsonb)
                on conflict (arquivo_id) do update set
                    execucao_id = excluded.execucao_id,
                    posicao = excluded.posicao,
                    contexto = excluded.contexto,
                    atualizado_em = now()
                """, execucaoId, arquivoId, posicao, contextoJson);
    }

    public void metadado(long arquivoId, String tipo, String chave, String valorJson) {
        jdbc.update("delete from carga_metadado where arquivo_id = ? and tipo = ?", arquivoId, tipo);
        jdbc.update("""
                insert into carga_metadado (arquivo_id, tipo, chave, valor) values (?, ?, ?, ?::jsonb)
                """, arquivoId, tipo, chave, valorJson);
    }

    public void rejeitar(long arquivoId, String camada, String motivo, String detalhe, long quantidade) {
        jdbc.update("""
                insert into carga_rejeitado (arquivo_id, camada, motivo, detalhe, quantidade)
                values (?, ?, ?, ?, ?)
                """, arquivoId, camada, motivo, detalhe == null ? null
                        : detalhe.substring(0, Math.min(detalhe.length(), 3000)), quantidade);
    }

    public List<Map<String, Object>> resumoExecucoes(int limite) {
        return jdbc.queryForList("""
                select * from carga_execucao order by id desc limit ?
                """, limite);
    }

    public List<Map<String, Object>> resumoRejeitados(int limite) {
        return jdbc.queryForList("""
                select camada, motivo, quantidade, registrado_em from carga_rejeitado
                order by id desc limit ?
                """, limite);
    }

    /** Apaga os dados ingeridos de uma camada e reseta seus arquivos para DESCOBERTO. */
    @Transactional
    public void reiniciarCamada(String camada, int ano) {
        List<String> tabelas = List.of(
                "bruto_votacao_secao", "bruto_votacao_candidato_munzona", "bruto_votacao_partido_munzona",
                "bruto_detalhe_votacao_munzona", "bruto_detalhe_votacao_secao", "bruto_relatorio_totalizacao",
                "bruto_historico_totalizacao", "bruto_gedai_log", "bruto_correspondencia",
                "boletim_urna", "bu_voto", "urna_log_evento", "urna_log_resumo", "rdv_metrica_urna");
        for (String tabela : tabelas) {
            jdbc.update("delete from " + tabela + " where arquivo_id in (select id from carga_arquivo "
                    + "where camada = ? and ano = ?)", camada, ano);
        }
        jdbc.update("delete from boletim_urna where id in (select b.id from boletim_urna b "
                + "join carga_arquivo a on a.id = b.arquivo_id where a.camada = ? and a.ano = ?)", camada, ano);
        jdbc.update("""
                delete from carga_checkpoint where arquivo_id in
                    (select id from carga_arquivo where camada = ? and ano = ?)
                """, camada, ano);
        jdbc.update("""
                delete from carga_rejeitado where arquivo_id in
                    (select id from carga_arquivo where camada = ? and ano = ?)
                """, camada, ano);
        jdbc.update("""
                delete from carga_metadado where arquivo_id in
                    (select id from carga_arquivo where camada = ? and ano = ?)
                """, camada, ano);
        jdbc.update("""
                update carga_arquivo set estado = 'DESCOBERTO', bytes = null, checksum_sha512 = null,
                        arquivo_local = null, erro = null
                where camada = ? and ano = ?
                """, camada, ano);
    }

    /** Apaga tudo de uma eleicao (dados ingeridos, inventario e achados/relatorios). */
    @Transactional
    public void reiniciarEleicao(int ano) {
        String[] tabelas = {
                "bu_voto", "boletim_urna", "urna_log_evento", "urna_log_resumo", "rdv_metrica_urna",
                "bruto_votacao_secao", "bruto_votacao_candidato_munzona", "bruto_votacao_partido_munzona",
                "bruto_detalhe_votacao_munzona", "bruto_detalhe_votacao_secao", "bruto_relatorio_totalizacao",
                "bruto_historico_totalizacao", "bruto_gedai_log", "bruto_correspondencia",
                "candidato", "partido", "municipio", "zona", "secao", "aptos",
                "analise_achado", "relatorio"};
        for (String tabela : tabelas) {
            jdbc.update("truncate table " + tabela + " restart identity");
        }
        jdbc.update("delete from carga_checkpoint");
        jdbc.update("delete from carga_rejeitado");
        jdbc.update("delete from carga_metadado");
        jdbc.update("delete from carga_arquivo where ano = ?", ano);
        jdbc.update("delete from carga_execucao where ano = ?", ano);
    }
}
