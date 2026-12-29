package br.com.urna.repository;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia e consulta dos achados das rotinas de analise. */
@Repository
public class AnaliseRepository {

    private final JdbcTemplate jdbc;

    public AnaliseRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void limparRotina(String rotina) {
        jdbc.update("delete from analise_achado where rotina = ?", rotina);
    }

    public void registrar(String rotina, String tipo, String severidade, String uf, Integer municipio,
                           String nomeMunicipio, Integer zona, Integer secao, Integer turno, Integer cargo,
                           String candidato, Double esperado, Double obtido, Double diferenca, String detalhe) {
        jdbc.update("""
                insert into analise_achado (rotina, tipo, severidade, uf, cd_municipio, nm_municipio,
                        nr_zona, nr_secao, turno, cd_cargo, candidato, valor_esperado, valor_obtido,
                        diferenca, detalhe)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rotina, tipo, severidade, uf, municipio, nomeMunicipio, zona, secao, turno, cargo,
                candidato, esperado, obtido, diferenca, detalhe);
    }

    public List<Map<String, Object>> listarAchados(String rotina, String tipo, Integer limite) {
        int limiteFinal = limite == null ? 500 : limite;
        StringBuilder filtros = new StringBuilder(" where 1=1 ");
        List<Object> args = new java.util.ArrayList<>();
        if (rotina != null && !rotina.isBlank()) {
            filtros.append(" and rotina = ? ");
            args.add(rotina);
        }
        if (tipo != null && !tipo.isBlank()) {
            filtros.append(" and tipo = ? ");
            args.add(tipo);
        }
        args.add(limiteFinal);
        return jdbc.queryForList("""
                select * from analise_achado""" + filtros + """
                 order by array_position(array['ALTA', 'MEDIA', 'INFO'], severidade::text), diferenca desc nulls last, id
                limit ?""", args.toArray());
    }

    public List<Map<String, Object>> resumoAchados() {
        return jdbc.queryForList("""
                select rotina, tipo, severidade, count(*) as total from analise_achado
                group by rotina, tipo, severidade order by rotina, tipo
                """);
    }
}
