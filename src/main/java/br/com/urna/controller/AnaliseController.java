package br.com.urna.controller;

import br.com.urna.repository.AnaliseRepository;
import br.com.urna.service.ResumoService;
import br.com.urna.service.analise.ConferenciaTotaisService;
import br.com.urna.service.analise.LogAnomaliasService;
import br.com.urna.service.analise.PerfilEstatisticoService;
import br.com.urna.service.analise.SanidadeService;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/analise")
public class AnaliseController {

    private final ConferenciaTotaisService conferencia;
    private final SanidadeService sanidade;
    private final LogAnomaliasService logs;
    private final PerfilEstatisticoService perfil;
    private final AnaliseRepository achados;
    private final ResumoService resumo;

    public AnaliseController(ConferenciaTotaisService conferencia, SanidadeService sanidade,
                             LogAnomaliasService logs, PerfilEstatisticoService perfil,
                             AnaliseRepository achados, ResumoService resumo) {
        this.conferencia = conferencia;
        this.sanidade = sanidade;
        this.logs = logs;
        this.perfil = perfil;
        this.achados = achados;
        this.resumo = resumo;
    }

    @PostMapping("/{rotina}/executar")
    public ResponseEntity<Map<String, Object>> executar(@PathVariable String rotina) {
        resumo.atualizar();
        int total = switch (rotina) {
            case "conferencia-totais" -> conferencia.executar();
            case "sanidade" -> sanidade.executar();
            case "logs-correspondencias" -> logs.executar();
            case "perfil-estatistico" -> perfil.executar();
            default -> -1;
        };
        if (total < 0) {
            return ResponseEntity.badRequest().body(Map.of(
                    "erro", "rotina desconhecida",
                    "opcoes", List.of("conferencia-totais", "sanidade",
                            "logs-correspondencias", "perfil-estatistico")));
        }
        return ResponseEntity.ok(Map.of("rotina", rotina, "achados", total));
    }

    @GetMapping("/achados")
    public List<Map<String, Object>> achados(@RequestParam(required = false) String rotina,
                                             @RequestParam(required = false) String tipo,
                                             @RequestParam(required = false) Integer limite) {
        return achados.listarAchados(rotina, tipo, limite);
    }

    @GetMapping("/achados/resumo")
    public List<Map<String, Object>> resumoAchados() {
        return achados.resumoAchados();
    }
}
