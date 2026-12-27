package br.com.urna.controller;

import br.com.urna.service.ResumoService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/resumo")
public class ResumoController {

    private final ResumoService resumo;

    public ResumoController(ResumoService resumo) {
        this.resumo = resumo;
    }

    @PostMapping("/atualizar")
    public Map<String, Object> atualizar() {
        resumo.atualizar();
        return Map.of("atualizado", true);
    }

    @GetMapping("/{dimensao}")
    public List<Map<String, Object>> consultar(@PathVariable String dimensao,
                                               @RequestParam(required = false) String uf,
                                               @RequestParam(required = false) Integer turno,
                                               @RequestParam(required = false) Integer cargo,
                                               @RequestParam(required = false) Integer limite,
                                               @RequestParam(required = false) Integer deslocamento) {
        return resumo.consultar(dimensao, uf, turno, cargo, limite, deslocamento);
    }

    @GetMapping("/cobertura")
    public Map<String, Object> cobertura() {
        return resumo.cobertura();
    }
}
