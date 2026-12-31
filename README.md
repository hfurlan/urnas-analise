# urnas-analise

Aplicação Spring Boot 4 (Java 25) que baixa os dados públicos das urnas do TSE
(portal de dados abertos), os carrega em Postgres local persistido (Docker com
diretório montado) e expõe endpoints para carga, resumo, reinício, rotinas de
análise/anomalia e geração de relatórios em JSON, CSV e HTML navegável.

## Resultado por eleição

| Eleição | Status | Execução | Observações |
|---|---|---|---|
| 2026 – 1º turno | ✅ **Aprovado** | 29/12/2026 | 2 seções com log parcial por troca de urna; 31 boletins sem log de urna (29 no exterior, 2 em MG) |
| 2026 – 2º turno | ✅ **Aprovado** | 29/12/2026 | 2 seções com log parcial por troca de urna; 29 boletins sem log de urna (todos no exterior) |

**Aprovado** quer dizer que a carga nacional terminou completa e que as
conferências automáticas (sanidade, CSV × boletim por UF, seção × zona e log ×
boletim) não apontaram divergência relevante sem explicação. As observações
indicam onde falta log: nesses votos não dá para conferir como o eleitor foi
identificado. Nas seções com log parcial, a votação começou em uma urna, foi
retomada em outra, e o pacote do TSE não traz o log do primeiro trecho.

O status vale só para o turno indicado e para os dados públicos do TSE na data da
execução. É o resultado das conferências deste projeto, não uma auditoria
oficial nem prova de ausência de fraude.

## Estrutura

```
src/main/java/br/com/urna
├── config        # propriedades, async e web (servir reports/)
├── controller    # APIs REST (carga, resumo, análise, relatórios)
├── domain       # enums/records de camadas, estados e inventário
├── integration  # cliente CKAN do portal do TSE
├── repository   # JDBC: inventário, execuções, COPY, achados
└── service       # catálogo, download, ingestores (CSV/BU/logs das urnas),
                  # carga, resumos e rotinas de análise
```

Documentação de estrutura dos arquivos do TSE: `docs/estrutura-arquivos.md`.
Procedimento de carga passo a passo: `docs/procedimento-carga.md`.

## Espaço em disco

Para processar a eleição de 2026 completa (dois turnos, todos os estados e o
exterior), reserve **50 GB livres**:

| Item | Espaço | Observação |
|---|---|---|
| Banco Postgres (`dados/postgres`) | 29 GB | medido ao fim da carga; votação por seção (12 GB) e votos dos boletins (8,5 GB) são as maiores tabelas |
| WAL do Postgres | até cerca de 4 GB | `max_wal_size` do `docker-compose.yml` |
| Zip em processamento (`staging/`) | até 1,3 GB | um por vez, removido após a ingestão; o maior é o boletim de SP |
| Margem livre exigida | 10 GB | abaixo disso novos downloads são bloqueados (`urna.marca-agua-bytes`) |
| Arquivos temporários do Postgres | restante | estimativa, não medida: consultas e visões materializadas |

Depois da carga ficam ocupados cerca de 31 GB. Com `urna.manter-zips=true`, some
8,5 GB. Os logs das urnas são lidos direto do TSE, sem baixar os pacotes. Os
relatórios ocupam cerca de 2 MB cada.

## Quickstart

```bash
docker compose up -d
mvn spring-boot:run

curl -X POST 'http://localhost:8080/api/carga/catalogo/atualizar?ano=2026'
curl -X POST 'http://localhost:8080/api/carga/iniciar?ano=2026'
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
A carga é sempre completa (todas as camadas, UFs e turnos do ano), roda em background
e é idempotente por arquivo, então "retomar" é apenas iniciar de novo.

| Endpoint | Descrição |
|---|---|
| `POST /api/carga/catalogo/atualizar?ano=` | Varre o catálogo CKAN do TSE (datasets `resultados-{ano}`, `resultados-{ano}-boletim-de-urna`, `resultados-{ano}-arquivos-transmitidos-para-totalizacao`, além dos datasets de correspondências, um por turno, descobertos por busca) e grava/atualiza o inventário de recursos em `carga_arquivo`. Retorna `{ano, recursos}` com o total de recursos catalogados. Deve ser o primeiro passo antes de qualquer carga. |
| `POST /api/carga/iniciar?ano=` | Inicia ou retoma a carga completa em background: responde `202 Accepted` imediatamente com `{execucao (id), ano}` e header `Location: /api/carga/execucoes/{id}`. Processa todos os arquivos do ano ainda não ingeridos, na ordem `csv → correspondencia → bu → transmitidos`; arquivos `INGERIDO` são ignorados, zips já baixados são reutilizados e os que estavam em erro são tentados de novo. Se todos os arquivos forem ingeridos, reconstrói as dimensões e atualiza as visões materializadas. Rejeita com `409` se já houver carga em execução (garantia também em nível de banco, válida entre instâncias). |
| `POST /api/carga/parar` | Solicita parada cooperativa da carga em execução (o pipeline conclui o arquivo corrente ou, nos logs, o lote de 200 urnas, e marca a execução como `PARADA`). Retorna `{parada: true}`. |
| `GET /api/carga/status` | Painel operacional: `{executando, execucoes (10 últimas com estado/progresso), inventario (arquivos por camada/estado), rejeitados (20 últimos downloads/ingestões falhos)}`. |
| `GET /api/carga/execucoes/{id}` | Detalhe de uma execução específica (alvo do `Location` retornado por `/iniciar`): linha de `carga_execucao` com estado e progresso; `404` se o id não existir. |
| `POST /api/carga/reiniciar?confirmar=true` | Zona destrutiva: apaga todos os dados carregados, de todos os anos, inclusive inventário e histórico de execuções (exige atualizar o catálogo antes da próxima carga). Retorna `400` sem `confirmar=true` e `409` com carga em execução. |

### Análise — `/api/analise`

Executa rotinas de cruzamento/anomalia sobre os dados já carregados e expõe os
achados persistidos em `analise_achado`. Cada execução de rotina limpa os achados
anteriores daquela rotina e os recalcula.

| Endpoint | Descrição |
|---|---|
| `POST /api/analise/{rotina}/executar` | Executa a rotina pedida sobre os resumos do fim da carga (para refazê-los, `POST /api/resumo/atualizar`). Rotinas válidas: `conferencia-totais`, `sanidade`, `logs-correspondencias`, `perfil-estatistico` (nome inválido retorna `400` com a lista de opções). Retorna `{rotina, achados}` com o total de achados registrados. Detalhe de cada rotina abaixo. |
| `GET /api/analise/achados?rotina=&tipo=&limite=` | Lista achados filtráveis por rotina e tipo, ordenados por severidade e diferença decrescente. `limite` padrão 500. Cada linha traz localização (UF, município, zona, seção, turno, cargo, candidato), valores esperado/obtido, diferença e detalhe textual. |
| `GET /api/analise/achados/resumo` | Contagem de achados agrupada por rotina, tipo e severidade. |

Rotinas de análise:

- **`conferencia-totais`** — confere totais de votos entre origens:
  `divergencia-csv-bu` (votos por cargo/turno/UF/votável somando BUs vs. CSV de
  votação por seção; severidade ALTA), `divergencia-secao-munzona` (votação por
  seção vs. votação por candidato em município/zona; MEDIA),
  `votos-sem-candidato-valido` (números que deixaram de ser candidatos; o TSE os
  conta como nulos técnicos; INFO) e `cargo-so-no-boletim` (eleição local fora do
  CSV do TSE, como o conselho distrital de Fernando de Noronha; INFO).
- **`sanidade`** — regras de plausibilidade por seção/urna:
  `comparecimento-maior-aptos`; `votos-maiores-aptos` e
  `votos-diferentes-comparecimento` (por cargo, considerando dois votos por eleitor
  quando há duas vagas de senador); `bu-ausente` (seção com
  votação mas sem boletim de urna), `bu-sem-votacao` (o inverso) e
  `munzona-inconsistente` (aptos/comparecimento por cargo e zona divergindo
  entre os arquivos de detalhe por seção e por município/zona).
- **`logs-correspondencias`** — anomalias operacionais por seção:
  `urna-diferente-da-esperada` (a urna usada não foi a prevista; INFO, pois a troca
  por defeito é rotina), `voto-fora-do-fluxo-normal` (voto vindo do sistema de
  apuração ou de boletim recuperado; MEDIA) e `log-difere-do-boletim` (votos
  contados no log diferentes do comparecimento do BU; ALTA).
- **`perfil-estatistico`** — ranking (limite 200) de `ranking-desvio-participacao`:
  desvio entre a participação relativa de um candidato em um município e a
  participação dele na UF inteira; severidade INFO, serve como triagem estatística.

### Resumos — `/api/resumo`

Consulta às visões materializadas e aos contadores de cobertura.

| Endpoint | Descrição |
|---|---|
| `POST /api/resumo/atualizar` | Refaz as visões materializadas (`mv_resumo_cargo_uf`, `mv_resumo_candidato_munzona`, `mv_resumo_comparecimento`, `mv_resumo_bu_cargo_uf`, `mv_resumo_origem`). É invocado automaticamente ao fim da carga; com o país inteiro leva cerca de 20 minutos. |
| `GET /api/resumo/{dimensao}?uf=&turno=&cargo=&limite=&deslocamento=` | Consulta paginada (`limite` padrão 200, `deslocamento` padrão 0). Dimensões: `cargo-uf` (votos por votável/cargo/turno/UF), `candidato-munzona` (votos por candidato em município/zona), `comparecimento` (aptos/comparecimento/abstenções por município), `origem` (votos CSV vs. votos BU e a diferença entre origens) e `inventario` (arquivos e bytes por camada/estado; ignora os filtros). Os filtros `uf`, `turno` e `cargo` aplicam-se às dimensões de visão materializada. Dimensão inválida gera erro `500` com mensagem de dimensão desconhecida. |
| `GET /api/resumo/cobertura` | Cobertura atual da base: arquivos por camada/estado, total de boletins de urna, total de votos de BU e total de linhas de votação por seção. |

Exemplo:

```bash
curl 'http://localhost:8080/api/resumo/origem?uf=SP&turno=1&limite=50'
```

### Urnas — `/api/urnas`

| Endpoint | Descrição |
|---|---|
| `GET /api/urnas/{uf}/{municipio}/{zona}/{secao}/{turno}/log` | Log original da urna em texto, buscado na hora no pacote do TSE a partir da posição gravada em `urna_log`. Os títulos de eleitor (o log traz os dos mesários) saem mascarados. `404` se o log da seção não foi carregado. |

### Relatórios — `/api/relatorios`

| Endpoint | Descrição |
|---|---|
| `POST /api/relatorios/gerar?escopo=` | Roda as quatro rotinas de análise, grava registro em `relatorio` e emite os artefatos `relatorio.json`, `achados.csv` (até 100 mil linhas) e `index.html` navegável no diretório `{urna.reports-dir}/{id}`. O parâmetro `escopo` (ex.: `2026`) é apenas rótulo do relatório. Retorna `{id}`. |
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

`csv` → `correspondencia` → `bu` → `transmitidos`. Dos pacotes `transmitidos` só se
leem os logs das urnas, por requisições parciais (Range), sem baixar nem guardar o
zip; se a carga parar, a próxima continua da urna em que estava. O RDV não é carregado.
Cada arquivo tem estado próprio (`DESCOBERTO/BAIXADO/INGERIDO/ERRO`),
checkpoint e idempotência por arquivo; zips podem ser descartados após
ingestão (`urna.manter-zips=false` por padrão) e há marca d'água de disco
(`urna.marca-agua-bytes`, padrão 10 GB livres).
