package br.com.urna.service.analise;

import br.com.urna.repository.AnaliseRepository;
import br.com.urna.service.SanidadeRegras;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Rotina sanidade: comparecimento acima de aptos, votos acima de aptos, BU
 * ausente para secao com votacao, BU sem votacao correspondente e totais de
 * municipio/zona inconsistentes entre as camadas de detalhe.
 */
@Service
public class SanidadeService {

    private static final String ROTINA = "sanidade";

    private final JdbcTemplate jdbc;
    private final AnaliseRepository achados;

    public SanidadeService(JdbcTemplate jdbc, AnaliseRepository achados) {
        this.jdbc = jdbc;
        this.achados = achados;
    }

    public int executar() {
        achados.limparRotina(ROTINA);
        int total = 0;
        total += checkComparecimento();
        total += checkVotosAcimaDeAptos();
        total += checkBuAusente();
        total += checkBuSemVotacao();
        total += checkMunzona();
        return total;
    }

    private int checkComparecimento() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select uf, cd_municipio, nm_municipio, nr_zona, nr_secao, turno,
                       qt_aptos, qt_comparecimento
                from bruto_detalhe_votacao_secao
                where qt_aptos is not null and qt_comparecimento is not null
                  and qt_comparecimento > qt_aptos
                """);
        for (Map<String, Object> l : linhas) {
            if (!SanidadeRegras.comparecimentoExcedeAptos(
                    inteiro(l.get("qt_aptos")), inteiro(l.get("qt_comparecimento")))) {
                continue;
            }
            registrar("comparecimento-maior-aptos", l, inteiro(l.get("qt_aptos")),
                    inteiro(l.get("qt_comparecimento")));
        }
        return linhas.size();
    }

    private int checkVotosAcimaDeAptos() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select v.uf, v.cd_municipio, max(v.nm_municipio) as nm_municipio, v.nr_zona,
                       v.nr_secao, v.turno, sum(v.qt_votos) as votos,
                       (select max(d.qt_aptos) from bruto_detalhe_votacao_secao d
                          where d.uf = v.uf and d.cd_municipio = v.cd_municipio
                            and d.nr_zona = v.nr_zona and d.nr_secao = v.nr_secao
                            and d.turno = v.turno) as aptos
                from bruto_votacao_secao v
                group by v.uf, v.cd_municipio, v.nr_zona, v.nr_secao, v.turno
                having sum(v.qt_votos) > coalesce(
                    (select max(d.qt_aptos) from bruto_detalhe_votacao_secao d
                      where d.uf = v.uf and d.cd_municipio = v.cd_municipio
                        and d.nr_zona = v.nr_zona and d.nr_secao = v.nr_secao
                        and d.turno = v.turno), 2147483647)
                """);
        for (Map<String, Object> l : linhas) {
            if (!SanidadeRegras.votosExcedemAptos(inteiro(l.get("votos")), inteiro(l.get("aptos")))) {
                continue;
            }
            registrar("votos-maiores-aptos", l, inteiro(l.get("aptos")), inteiro(l.get("votos")));
        }
        return linhas.size();
    }

    private int checkBuAusente() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select distinct on (v.uf, v.cd_municipio, v.nr_zona, v.nr_secao, v.turno)
                       v.uf, v.cd_municipio, v.nm_municipio, v.nr_zona, v.nr_secao, v.turno
                from bruto_votacao_secao v
                left join boletim_urna b
                       on b.uf = v.uf and b.cd_municipio = v.cd_municipio
                      and b.nr_zona = v.nr_zona and b.nr_secao = v.nr_secao and b.turno = v.turno
                where b.id is null
                """);
        for (Map<String, Object> l : linhas) {
            registrar("bu-ausente", l, null, null);
        }
        return linhas.size();
    }

    private int checkBuSemVotacao() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select b.uf, b.cd_municipio, b.nm_municipio, b.nr_zona, b.nr_secao, b.turno
                from boletim_urna b
                left join bruto_votacao_secao v
                       on v.uf = b.uf and v.cd_municipio = b.cd_municipio
                      and v.nr_zona = b.nr_zona and v.nr_secao = b.nr_secao and v.turno = b.turno
                where v.id is null
                """);
        for (Map<String, Object> l : linhas) {
            registrar("bu-sem-votacao", l, null, null);
        }
        return linhas.size();
    }

    private int checkMunzona() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                with por_secao as (
                    select uf, cd_municipio, nr_zona, turno,
                           sum(qt_comparecimento) as comparecimento,
                           sum(qt_aptos) as aptos
                    from bruto_detalhe_votacao_secao
                    group by uf, cd_municipio, nr_zona, turno
                ), por_munzona as (
                    select uf, cd_municipio, nr_zona, turno,
                           sum(qt_comparecimento) as comparecimento,
                           sum(qt_aptos) as aptos
                    from bruto_detalhe_votacao_munzona
                    group by uf, cd_municipio, nr_zona, turno
                )
                select coalesce(s.uf, m.uf) as uf, coalesce(s.cd_municipio, m.cd_municipio) as cd_municipio,
                       coalesce(s.nr_zona, m.nr_zona) as nr_zona, coalesce(s.turno, m.turno) as turno,
                       s.aptos as aptos_secao, m.aptos as aptos_munzona,
                       s.comparecimento as comp_secao, m.comparecimento as comp_munzona
                from por_secao s
                full outer join por_munzona m
                      on m.uf = s.uf and m.cd_municipio = s.cd_municipio
                     and m.nr_zona = s.nr_zona and m.turno = s.turno
                where coalesce(s.comparecimento, -1) <> coalesce(m.comparecimento, -1)
                   or coalesce(s.aptos, -1) <> coalesce(m.aptos, -1)
                """);
        for (Map<String, Object> l : linhas) {
            achados.registrar(ROTINA, "munzona-inconsistente", SanidadeRegras.severidadePara("munzona-inconsistente"),
                    texto(l.get("uf")), inteiro(l.get("cd_municipio")), null,
                    inteiro(l.get("nr_zona")), null, inteiro(l.get("turno")), null, null,
                    decimal(l.get("comp_munzona")), decimal(l.get("comp_secao")), null,
                    "aptos_munzona=" + texto(l.get("aptos_munzona"))
                            + " aptos_secao=" + texto(l.get("aptos_secao")));
        }
        return linhas.size();
    }

    private void registrar(String tipo, Map<String, Object> l, Integer esperado, Integer obtido) {
        achados.registrar(ROTINA, tipo, SanidadeRegras.severidadePara(tipo),
                texto(l.get("uf")), inteiro(l.get("cd_municipio")), texto(l.get("nm_municipio")),
                inteiro(l.get("nr_zona")), inteiro(l.get("nr_secao")), inteiro(l.get("turno")),
                null, null,
                esperado == null ? null : esperado.doubleValue(),
                obtido == null ? null : obtido.doubleValue(), null, null);
    }

    private static String texto(Object valor) {
        return valor == null ? null : valor.toString();
    }

    private static Integer inteiro(Object valor) {
        return valor == null ? null : ((Number) valor).intValue();
    }

    private static Double decimal(Object valor) {
        return valor == null ? null : ((Number) valor).doubleValue();
    }
}
