# urnas-analise

Aplicação Spring Boot 4 (Java 25) que baixa os dados públicos das urnas do TSE
(portal de dados abertos), os carrega em Postgres local persistido (Docker com
diretório montado) e expõe endpoints para carga, resumo, reinício, rotinas de
análise/anomalia e geração de relatórios em JSON, CSV e HTML navegável.

## Estrutura

```
src/main/java/br/com/urna
├── config        # propriedades, async e web (servir reports/)
├── controller    # APIs REST (carga, resumo, análise, relatórios)
├── domain       # enums/records de camadas, estados e inventário
├── integration  # cliente CKAN do portal do TSE
├── repository   # JDBC: inventário, execuções, COPY, achados
└── service       # catálogo, download, ingestores (CSV/BU/LOG/RDV),
                  # orquestração, resumos e rotinas de análise
```

Documentação de estrutura dos arquivos do TSE: `docs/estrutura-arquivos.md`.
Procedimento de carga passo a passo: `docs/procedimento-carga.md`.

## Quickstart

```bash
docker compose up -d
mvn spring-boot:run

curl -X POST 'http://localhost:8080/api/carga/catalogo/atualizar?ano=2026'
curl -X POST http://localhost:8080/api/carga/iniciar -H 'Content-Type: application/json' -d '{"ano": 2026}'
curl http://localhost:8080/api/carga/status
```

Análise e relatórios:

```bash
curl -X POST http://localhost:8080/api/analise/conferencia-totais/executar
curl -X POST 'http://localhost:8080/api/relatorios/gerar?escopo=2026'
```

O relatório HTML fica em `http://localhost:8080/relatorios/arquivos/{id}/index.html`.

## Cliente de Postgres

O compose também sobe o Adminer, cliente web de banco, em `http://localhost:8081`.
Ao abrir, use servidor `postgres`, usuário `urnas`, senha `urnas` e banco `urnas`
(o campo "Sistema" fica em PostgreSQL). Para subi-lo isoladamente:

```bash
docker compose up -d adminer
```

## Endpoints da API

Base: `http://localhost:8080`. Todos os corpos de requisição e respostas são JSON,
exceto o relatório HTML servido estaticamente. O ano padrão em toda a API é `2026`.

### Carga — `/api/carga`

Controla o pipeline de ingestão (catálogo → download → ingestão → dimensões/resumos).
As cargas rodam em background e são idempotentes por arquivo (cada arquivo tem estado
e checkpoint próprios), então "retomar" é apenas iniciar de novo.

| Endpoint | Descrição |
|---|---|
| `POST /api/carga/catalogo/atualizar?ano=` | Varre o catálogo CKAN do TSE (datasets `resultados-{ano}`, `resultados-{ano}-boletim-de-urna`, além dos slugs variáveis descobertos por busca: transmitidos, GEDAI, correspondências) e grava/atualiza o inventário de recursos em `carga_arquivo`. Retorna `{ano, recursos}` com o total de recursos catalogados. Deve ser o primeiro passo antes de qualquer carga. |
| `POST /api/carga/iniciar` | Inicia a carga assíncrona em background: responde `202 Accepted` imediatamente com `{execucao (id), ano, camadas}` e header `Location: /api/carga/execucoes/{id}` (o processamento roda em thread dedicada, sem manter a conexão HTTP aberta). Corpo opcional: `{"ano", "turnos": [1,2], "camadas": ["csv","bu"], "ufs": ["SP"]}`. Sem filtros, processa todas as camadas na ordem configurada (`csv → correspondencia → gedai → bu → transmitidos → rdv-vota → log`) e todos os arquivos do ano. Ao concluir sem parada, reconstrói as dimensões e atualiza as visões materializadas. Arquivos já `INGERIDO` são pulados (retomada barata); rejeita com `409` se já houver carga em execução (garantia também em nível de banco, válida entre instâncias). |
| `POST /api/carga/retomar` | Mesmos parâmetros e contrato (`202`) de `/iniciar`; reexecuta a carga aproveitando os checkpoints: pula arquivos já ingeridos, reutiliza zips `BAIXADO` ainda presentes localmente e tenta novamente os que estavam em erro. |
| `POST /api/carga/parar` | Solicita parada cooperativa da carga em execução (o pipeline conclui o arquivo corrente e marca a execução como `PARADA`). Retorna `{parada: true}`. |
| `GET /api/carga/status` | Painel operacional: `{executando, execucoes (10 últimas com estado/progresso), inventario (arquivos por camada/estado), rejeitados (20 últimos downloads/ingestões falhos)}`. |
| `GET /api/carga/execucoes/{id}` | Detalhe de uma execução específica (alvo do `Location` retornado por `/iniciar`): linha de `carga_execucao` com estado e progresso; `404` se o id não existir. |
| `POST /api/carga/reiniciar` | Zona destrutiva: apaga dados para reprocessar. Corpo obrigatório `{"confirmar": true, "escopo": "camada" ou "eleicao", "camada": "<codigo>", "ano":}`. `escopo=camada` limpa apenas os dados da camada informada naquele ano; `escopo=eleicao` limpa tudo do ano. Retorna `400` sem `confirmar=true` ou com escopo inválido, e `409` com carga em execução. |

Exemplos:

```bash
# só segundo turno, apenas camadas de BU, só SP
curl -X POST http://localhost:8080/api/carga/iniciar \
  -H 'Content-Type: application/json' \
  -d '{"ano": 2026, "turnos": [2], "camadas": ["bu"], "ufs": ["SP"]}'

# limpar e recarregar a camada bu de 2026
curl -X POST http://localhost:8080/api/carga/reiniciar \
  -H 'Content-Type: application/json' \
  -d '{"confirmar": true, "escopo": "camada", "camada": "bu", "ano": 2026}'
```

### Análise — `/api/analise`

Executa rotinas de cruzamento/anomalia sobre os dados já carregados e expõe os
achados persistidos em `analise_achado`. Cada execução de rotina limpa os achados
anteriores daquela rotina e os recalcula.

| Endpoint | Descrição |
|---|---|
| `POST /api/analise/{rotina}/executar` | Atualiza as visões materializadas e executa a rotina pedida. Rotinas válidas: `conferencia-totais`, `sanidade`, `logs-correspondencias`, `perfil-estatistico` (nome inválido retorna `400` com a lista de opções). Retorna `{rotina, achados}` com o total de achados registrados. Detalhe de cada rotina abaixo. |
| `GET /api/analise/achados?rotina=&tipo=&limite=` | Lista achados filtráveis por rotina e tipo, ordenados por severidade e diferença decrescente. `limite` padrão 500. Cada linha traz localização (UF, município, zona, seção, turno, cargo, candidato), valores esperado/obtido, diferença e detalhe textual. |
| `GET /api/analise/achados/resumo` | Contagem de achados agrupada por rotina, tipo e severidade. |

Rotinas de análise:

- **`conferencia-totais`** — confere totais de votos entre origens:
  `divergencia-csv-bu` (votos por cargo/turno/UF/votável somando BUs vs. CSV de
  votação por seção; severidade ALTA) e `divergencia-secao-munzona` (votação por
  seção vs. votação por candidato em município/zona; MEDIA).
- **`sanidade`** — regras de plausibilidade por seção/urna:
  `comparecimento-maior-aptos`, `votos-maiores-aptos`, `bu-ausente` (seção com
  votação mas sem boletim de urna), `bu-sem-votacao` (o inverso) e
  `munzona-inconsistente` (aptos/comparecimento agregados por zona divergindo
  entre os arquivos de detalhe por seção e por município/zona).
- **`logs-correspondencias`** — anomalias operacionais:
  `urna-com-erros` (resumo de log da urna com erros; ALTA),
  `evento-anomalo` (tipos de evento contendo erro/falha/anomalia, agrupados por
  UF), `correspondencia-nao-efetivada` (cenario de urna de contingência não
  efetivado, por UF/turno) e `rdv-intervalo-suspeito` (RDV com ritmo de votação
  abaixo de 1 voto por segundo).
- **`perfil-estatistico`** — ranking (limite 200) de `ranking-desvio-participacao`:
  desvio entre a participação relativa de um candidato em um município e a
  participação dele na UF inteira; severidade INFO, serve como triagem estatística.

### Resumos — `/api/resumo`

Consulta às visões materializadas e aos contadores de cobertura.

| Endpoint | Descrição |
|---|---|
| `POST /api/resumo/atualizar` | Refaz as visões materializadas (`mv_resumo_cargo_uf`, `mv_resumo_candidato_munzona`, `mv_resumo_comparecimento`, `mv_resumo_bu_cargo_uf`, `mv_resumo_origem`). É invocado automaticamente ao fim da carga, nas rotinas de análise e na geração de relatório. |
| `GET /api/resumo/{dimensao}?uf=&turno=&cargo=&limite=&deslocamento=` | Consulta paginada (`limite` padrão 200, `deslocamento` padrão 0). Dimensões: `cargo-uf` (votos por votável/cargo/turno/UF), `candidato-munzona` (votos por candidato em município/zona), `comparecimento` (aptos/comparecimento/abstenções por município), `origem` (votos CSV vs. votos BU e a diferença entre origens) e `inventario` (arquivos e bytes por camada/estado; ignora os filtros). Os filtros `uf`, `turno` e `cargo` aplicam-se às dimensões de visão materializada. Dimensão inválida gera erro `500` com mensagem de dimensão desconhecida. |
| `GET /api/resumo/cobertura` | Cobertura atual da base: arquivos por camada/estado, total de boletins de urna, total de votos de BU e total de linhas de votação por seção. |

Exemplo:

```bash
curl 'http://localhost:8080/api/resumo/origem?uf=SP&turno=1&limite=50'
```

### Relatórios — `/api/relatorios`

| Endpoint | Descrição |
|---|---|
| `POST /api/relatorios/gerar?escopo=` | Executa o ciclo completo: atualiza resumos, roda as quatro rotinas de análise, grava registro em `relatorio` e emite os artefatos `relatorio.json`, `achados.csv` (até 100 mil linhas) e `index.html` navegável no diretório `{urna.reports-dir}/{id}`. O parâmetro `escopo` (ex.: `2026`) é apenas rótulo do relatório. Retorna `{id}`. |
| `GET /api/relatorios` | Lista relatórios gerados (id, rotina, escopo, data) em ordem decrescente. |
| `GET /api/relatorios/{id}` | Retorna o metadado de um relatório específico, ou `404` se não existir. |
| `GET /relatorios/arquivos/{id}/index.html` | Serviço estático: o HTML navegável do relatório `{id}`, servido direto do diretório de relatórios (o mesmo vale para os arquivos `.json` e `.csv` da pasta). |

## Testes

```bash
mvn test     # suíte unitária
mvn verify    # suíte integrada (Testcontainers: Postgres dedicado)
```

> A suíte integrada (`mvn verify`) exige Docker ativo, pois os testes
> `*IntegracaoTest` sobem um Postgres dedicado via Testcontainers. A esteira
> de CI (`.github/workflows/ci.yml`) roda os dois jobs em todo PR e push em
> `main`: `testes-unitarios` (`mvn test`) e `testes-integrados` (`mvn verify`,
> com Docker do runner), ambos exigidos pela proteção de branch.


## Camadas de carga

`csv` → `correspondencia` → `gedai` → `bu` → `transmitidos` (BU/LOG/RDV/VOTA).
Cada arquivo tem estado próprio (`DESCOBERTO/BAIXADO/INGERIDO/ERRO`),
checkpoint e idempotência por arquivo; zips podem ser descartados após
ingestão (`urna.manter-zips=false` por padrão) e há marca d'água de disco
(`urna.marca-agua-bytes`, padrão 10 GB livres).
