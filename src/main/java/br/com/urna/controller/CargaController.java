package br.com.urna.controller;

import br.com.urna.service.CatalogoService;
import br.com.urna.service.OrquestracaoService;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/carga")
public class CargaController {

    private static final int ANO_PADRAO = 2026;

    private final CatalogoService catalogo;
    private final OrquestracaoService orquestracao;

    public CargaController(CatalogoService catalogo, OrquestracaoService orquestracao) {
        this.catalogo = catalogo;
        this.orquestracao = orquestracao;
    }

    @PostMapping("/catalogo/atualizar")
    public Map<String, Object> atualizarCatalogo(@RequestParam(required = false) Integer ano) {
        int anoFinal = ano == null ? ANO_PADRAO : ano;
        int recursos = catalogo.atualizar(anoFinal);
        return Map.of("ano", anoFinal, "recursos", recursos);
    }

    /** Aceita a carga para execucao em background; responda o progresso em /status ou /execucoes/{id}. */
    @PostMapping("/iniciar")
    public ResponseEntity<Map<String, Object>> iniciar(@RequestBody(required = false) ApiDtos.CargaRequest corpo) {
        try {
            int ano = corpo == null ? ANO_PADRAO : corpo.anoOu(ANO_PADRAO);
            List<Integer> turnos = corpo == null ? null : corpo.turnos();
            List<String> camadas = corpo == null ? null : corpo.camadas();
            List<String> ufs = corpo == null ? null : corpo.ufs();
            long execucao = orquestracao.iniciar(ano, turnos, camadas, ufs);
            return ResponseEntity.accepted()
                    .header("Location", "/api/carga/execucoes/" + execucao)
                    .body(Map.of("execucao", execucao, "ano", ano,
                            "camadas", orquestracao.camadasOrdenadas()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("erro", e.getMessage()));
        }
    }

    /** Mesmo contrato de /iniciar: aceita a retomada para background. */
    @PostMapping("/retomar")
    public ResponseEntity<Map<String, Object>> retomar(@RequestBody(required = false) ApiDtos.CargaRequest corpo) {
        try {
            int ano = corpo == null ? ANO_PADRAO : corpo.anoOu(ANO_PADRAO);
            orquestracao.retomar(ano, corpo == null ? null : corpo.turnos(),
                    corpo == null ? null : corpo.camadas(), corpo == null ? null : corpo.ufs());
            return ResponseEntity.accepted()
                    .body(Map.of("retomada", true, "ano", ano));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("erro", e.getMessage()));
        }
    }

    @PostMapping("/parar")
    public Map<String, Object> parar() {
        orquestracao.parar();
        return Map.of("parada", true);
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return orquestracao.status();
    }

    /** Detalhe (estado/progresso) de uma execucao especifica, alvo do Location retornado por /iniciar. */
    @GetMapping("/execucoes/{id}")
    public ResponseEntity<Map<String, Object>> execucao(@PathVariable long id) {
        Map<String, Object> detalhe = orquestracao.detalheExecucao(id);
        if (detalhe == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(detalhe);
    }

    @PostMapping("/reiniciar")
    public ResponseEntity<Map<String, Object>> reiniciar(
            @RequestBody ApiDtos.ReiniciarRequest corpo,
            @RequestParam(required = false) Integer ano) {
        try {
            int anoFinal = corpo.ano() != null ? corpo.ano()
                    : (ano != null ? ano : ANO_PADRAO);
            return ResponseEntity.ok(orquestracao.reiniciar(corpo.confirmar(),
                    corpo.escopo(), corpo.camada(), anoFinal));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("erro", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("erro", e.getMessage()));
        }
    }
}
