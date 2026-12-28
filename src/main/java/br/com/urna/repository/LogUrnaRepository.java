package br.com.urna.repository;

import br.com.urna.integration.ZipRemoto.Entrada;
import br.com.urna.service.LogUrnaService.UrnaLida;
import br.com.urna.service.ResumoLogUrna;
import br.com.urna.service.ResumoLogUrna.Tipo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia dos resumos de log das urnas. */
@Repository
public class LogUrnaRepository {

    /** Onde o log original esta: zip do TSE e posicao da entrada dentro dele. */
    public record Referencia(String url, String entrada, long posicao, long tamanho, long crc) {
    }

    private final JdbcTemplate jdbc;

    public LogUrnaRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Set<String> entradasGravadas(long arquivoId) {
        return new HashSet<>(jdbc.queryForList(
                "select entrada from urna_log where arquivo_id = ?", String.class, arquivoId));
    }

    @Transactional
    public void gravar(long arquivoId, int turno, List<UrnaLida> urnas) {
        Map<Tipo, Integer> tipos = tipos(urnas);
        List<Long> ids = jdbc.queryForList(
                "select nextval('urna_log_id_seq') from generate_series(1, ?)", Long.class, urnas.size());
        List<Object[]> logs = new ArrayList<>();
        List<Object[]> eventos = new ArrayList<>();
        for (int i = 0; i < urnas.size(); i++) {
            long id = ids.get(i);
            UrnaLida u = urnas.get(i);
            logs.add(linha(id, arquivoId, turno, u, tipos));
            u.resumo().eventos().forEach((evento, quantidade) -> eventos.add(new Object[] {
                    id, evento.faixa(), tipos.get(evento.tipo()), quantidade}));
        }
        jdbc.batchUpdate("""
                insert into urna_log (id, arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno, urna_serial,
                        qt_habilitados, qt_por_biometria, qt_digital_nao_reconhecida, qt_sem_tentar_digital,
                        qt_liberados_mesario, qt_votos, qt_tentativas_digital, qt_dado_nao_confere,
                        qt_ja_votou, qt_suspensos, maior_sequencia_sem_biometria, primeiro_voto, ultimo_voto,
                        duracao_minima_seg, duracao_mediana_seg, faixa_inicial, habilitados_por_faixa,
                        sem_biometria_por_faixa, tipos, quantidades, qt_logs_anteriores,
                        entrada, entrada_posicao, entrada_tamanho, entrada_crc,
                        bu_posicao, bu_tamanho, rdv_posicao, rdv_tamanho)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                        ?::smallint[], ?::smallint[], ?::smallint[], ?::integer[], ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, logs);
        jdbc.batchUpdate(
                "insert into urna_log_evento (log_id, faixa, tipo_id, quantidade) values (?, ?, ?, ?)", eventos);
    }

    private static Object[] linha(long id, long arquivoId, int turno, UrnaLida u, Map<Tipo, Integer> tipos) {
        ResumoLogUrna r = u.resumo();
        int[] faixas = r.limitesFaixas();
        List<Integer> tipoIds = new ArrayList<>();
        List<Integer> quantidades = new ArrayList<>();
        r.contagem().forEach((tipo, quantidade) -> {
            tipoIds.add(tipos.get(tipo));
            quantidades.add(quantidade);
        });
        Entrada e = u.log();
        return new Object[] {id, arquivoId, u.uf(), u.municipio(), u.zona(), u.secao(), turno, r.serial(),
                r.habilitados(), r.porBiometria(), r.digitalNaoReconhecida(), r.semTentarDigital(),
                r.liberadosMesario(), r.votos(), r.tentativasDigital(), r.dadoNaoConfere(),
                r.jaVotou(), r.suspensos(), r.maiorSequenciaSemBiometria(), r.primeiroVoto(), r.ultimoVoto(),
                r.duracaoMinima(), r.duracaoMediana(), faixas == null ? null : faixas[0],
                faixas == null ? null : vetor(r.habilitadosPorFaixa(), faixas),
                faixas == null ? null : vetor(r.semBiometriaPorFaixa(), faixas),
                vetor(tipoIds), vetor(quantidades), u.anteriores(),
                e.nome(), e.posicao(), e.tamanho(), e.crc(),
                u.bu() == null ? null : u.bu().posicao(), u.bu() == null ? null : u.bu().tamanho(),
                u.rdv() == null ? null : u.rdv().posicao(), u.rdv() == null ? null : u.rdv().tamanho()};
    }

    private Map<Tipo, Integer> tipos(List<UrnaLida> urnas) {
        Set<Tipo> usados = new HashSet<>();
        urnas.forEach(u -> usados.addAll(u.resumo().contagem().keySet()));
        Map<Tipo, Integer> ids = new HashMap<>();
        jdbc.query("select id, app, nivel, mensagem from urna_log_tipo", rs -> {
            ids.put(new Tipo(rs.getString(2), rs.getString(3), rs.getString(4)), rs.getInt(1));
        });
        for (Tipo t : usados) {
            ids.computeIfAbsent(t, novo -> jdbc.queryForObject(
                    "insert into urna_log_tipo (app, nivel, mensagem) values (?, ?, ?) returning id",
                    Integer.class, novo.app(), novo.nivel(), novo.mensagem()));
        }
        return ids;
    }

    public Optional<Referencia> referencia(String uf, int municipio, int zona, int secao, int turno) {
        return jdbc.query("""
                select a.url, l.entrada, l.entrada_posicao, l.entrada_tamanho, l.entrada_crc
                from urna_log l join carga_arquivo a on a.id = l.arquivo_id
                where l.uf = ? and l.cd_municipio = ? and l.nr_zona = ? and l.nr_secao = ? and l.turno = ?
                """, (rs, i) -> new Referencia(rs.getString(1), rs.getString(2), rs.getLong(3),
                        rs.getLong(4), rs.getLong(5)), uf, municipio, zona, secao, turno)
                .stream().findFirst();
    }

    private static String vetor(int[] valores, int[] limites) {
        List<Integer> parte = new ArrayList<>();
        for (int i = limites[0]; i <= limites[1]; i++) {
            parte.add(valores[i]);
        }
        return vetor(parte);
    }

    /** Literal de array do Postgres. */
    private static String vetor(List<Integer> valores) {
        return valores.toString().replace('[', '{').replace(']', '}');
    }
}
