package br.com.urna.service.analise;

import br.com.urna.repository.AnaliseRepository;
import br.com.urna.service.SanidadeRegras;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Rotina sanidade: comparecimento acima de aptos, votos que nao fecham com o
 * comparecimento, BU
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
        total += checkVotos();
        total += checkBuAusente();
        total += checkBuSemVotacao();
        total += checkMunzona();
        return total;
    }

    private int checkComparecimento() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select uf, cd_municipio, nm_municipio, nr_zona, nr_secao, turno,
                       cd_cargo, qt_aptos, qt_comparecimento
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

    /**
     * Por cargo, pois aptos e comparecimento variam entre cargos. Cada eleitor
     * da um voto por vaga (dois para senador quando a eleicao renova 2/3), e
     * brancos e nulos contam como votos. Uma UF por vez para usar o indice.
     */
    private int checkVotos() {
        int total = 0;
        for (String uf : jdbc.queryForList(
                "select distinct uf from bruto_detalhe_votacao_secao order by uf", String.class)) {
            List<Map<String, Object>> linhas = jdbc.queryForList("""
                    with votos as materialized (
                        select cd_municipio, nr_zona, nr_secao, turno, cd_cargo, sum(qt_votos) as votos
                        from bruto_votacao_secao where uf = ?
                        group by cd_municipio, nr_zona, nr_secao, turno, cd_cargo
                    ), secoes as (
                        select d.*, coalesce(v.votos, 0) as votos,
                               greatest(1, round(sum(v.votos) over (partition by turno, cd_cargo)
                                   / nullif(sum(d.qt_comparecimento) over (partition by turno, cd_cargo), 0)))
                                   as vagas
                        from bruto_detalhe_votacao_secao d
                        left join votos v using (cd_municipio, nr_zona, nr_secao, turno, cd_cargo)
                        where d.uf = ?
                    )
                    select uf, cd_municipio, nm_municipio, nr_zona, nr_secao, turno, cd_cargo,
                           qt_aptos * vagas as maximo, qt_comparecimento * vagas as esperado, votos
                    from secoes where votos <> qt_comparecimento * vagas
                    """, uf, uf);
            for (Map<String, Object> l : linhas) {
                boolean acima = SanidadeRegras.votosExcedemAptos(
                        inteiro(l.get("votos")), inteiro(l.get("maximo")));
                registrar(acima ? "votos-maiores-aptos" : "votos-diferentes-comparecimento", l,
                        inteiro(l.get(acima ? "maximo" : "esperado")), inteiro(l.get("votos")));
            }
            total += linhas.size();
        }
        return total;
    }

    private int checkBuAusente() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                select d.uf, d.cd_municipio, max(d.nm_municipio) as nm_municipio, d.nr_zona, d.nr_secao, d.turno
                from bruto_detalhe_votacao_secao d
                where d.qt_comparecimento > 0 and not exists (
                    select 1 from boletim_urna b
                    where b.uf = d.uf and b.cd_municipio = d.cd_municipio
                      and b.nr_zona = d.nr_zona and b.nr_secao = d.nr_secao and b.turno = d.turno)
                group by d.uf, d.cd_municipio, d.nr_zona, d.nr_secao, d.turno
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
                where not exists (
                    select 1 from bruto_detalhe_votacao_secao d
                    where d.uf = b.uf and d.cd_municipio = b.cd_municipio
                      and d.nr_zona = b.nr_zona and d.nr_secao = b.nr_secao and d.turno = b.turno)
                """);
        for (Map<String, Object> l : linhas) {
            registrar("bu-sem-votacao", l, null, null);
        }
        return linhas.size();
    }

    private int checkMunzona() {
        List<Map<String, Object>> linhas = jdbc.queryForList("""
                with por_secao as (
                    select uf, cd_municipio, nr_zona, turno, cd_cargo,
                           sum(qt_comparecimento) as comparecimento,
                           sum(qt_aptos) as aptos
                    from bruto_detalhe_votacao_secao
                    group by uf, cd_municipio, nr_zona, turno, cd_cargo
                ), por_munzona as (
                    select uf, cd_municipio, nr_zona, turno, cd_cargo,
                           sum(qt_comparecimento) as comparecimento,
                           sum(qt_aptos) as aptos
                    from bruto_detalhe_votacao_munzona
                    group by uf, cd_municipio, nr_zona, turno, cd_cargo
                )
                select coalesce(s.uf, m.uf) as uf, coalesce(s.cd_municipio, m.cd_municipio) as cd_municipio,
                       coalesce(s.nr_zona, m.nr_zona) as nr_zona, coalesce(s.turno, m.turno) as turno,
                       coalesce(s.cd_cargo, m.cd_cargo) as cd_cargo,
                       s.aptos as aptos_secao, m.aptos as aptos_munzona,
                       s.comparecimento as comp_secao, m.comparecimento as comp_munzona
                from por_secao s
                full outer join por_munzona m
                      on m.uf = s.uf and m.cd_municipio = s.cd_municipio
                     and m.nr_zona = s.nr_zona and m.turno = s.turno
                     and m.cd_cargo = s.cd_cargo
                where coalesce(s.comparecimento, -1) <> coalesce(m.comparecimento, -1)
                   or coalesce(s.aptos, -1) <> coalesce(m.aptos, -1)
                """);
        for (Map<String, Object> l : linhas) {
            achados.registrar(ROTINA, "munzona-inconsistente", SanidadeRegras.severidadePara("munzona-inconsistente"),
                    texto(l.get("uf")), inteiro(l.get("cd_municipio")), null,
                    inteiro(l.get("nr_zona")), null, inteiro(l.get("turno")), inteiro(l.get("cd_cargo")), null,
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
                inteiro(l.get("cd_cargo")), null,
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
