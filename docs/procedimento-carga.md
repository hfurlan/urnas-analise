# Procedimento de carga (execução local)

Passo a passo completo para carregar os dados das urnas em um Postgres local
persistido e gerar os relatórios. Requisitos: Docker, JDK 25 e Maven
(`JAVA_HOME` apontando para o JDK 25).

> Se o serviço do Docker estiver parado (estado verificado nesta máquina),
> inicie-o antes de seguir: `sudo systemctl start docker` (o usuário já faz
> parte do grupo `docker`; sem o daemon ativo nem o `docker compose` nem os
> testes integrados com Testcontainers conseguem subir containers).


## 1. Subir o Postgres persistido

```bash
cd urnas-analise
docker compose up -d
```

O container monta `./dados/postgres` como diretório de dados: parar/remover o
container **não** perde os dados carregados. A aplicação espera a URL
`jdbc:postgresql://localhost:5432/urnas` (usuário/senha `urnas/urnas`), já
configurada em `application.yml`.

## 2. Subir a aplicação

```bash
export JAVA_HOME=/usr/lib/jvm/jdk-25.0.3-oracle-x64   # ajuste ao seu JDK 25
mvn spring-boot:run
```

As migrações Flyway criam todas as tabelas na primeira execução. A saúde está
em `http://localhost:8080/actuator/health`.

## 3. Atualizar o catálogo

```bash
curl -X POST 'http://localhost:8080/api/carga/catalogo/atualizar?ano=2026'
```

Descobre via CKAN todos os recursos das camadas (CSVs, BU, transmitidos,
Gedai, correspondências) e grava o inventário em `carga_arquivo`.

## 4. Executar a carga

Carga completa (todas as camadas, na ordem CSV → correspondências → Gedai →
BU → transmitidos):

```bash
curl -X POST http://localhost:8080/api/carga/iniciar \
  -H 'Content-Type: application/json' \
  -d '{"ano": 2026}'
```

A chamada é assíncrona: responde imediatamente `202 Accepted` com o corpo
`{execucao (id), ano, camadas}` e o header `Location` apontando para
`GET /api/carga/execucoes/{id}`, onde o estado (`EXECUTANDO` →
`CONCLUIDA`/`PARADA`/`CONCLUIDA_COM_ERROS`/`ABORTADA`) e o progresso
(`arquivos_concluidos`/`arquivos_totais`) podem ser acompanhados até o fim.
Uma nova tentativa de carga enquanto uma execução está `EXECUTANDO` recebe
`409` (o banco garante execução única ativa via índice parcial em
`carga_execucao`, válido mesmo para mais de uma instância da aplicação).
Execuções que ficam `EXECUTANDO` por queda da aplicação são marcadas
`ABORTADA` na inicialização seguinte.
Carga parcial para iteração rápida (por exemplo, só uma UF nos CSVs e no BU):

```bash
curl -X POST http://localhost:8080/api/carga/iniciar \
  -H 'Content-Type: application/json' \
  -d '{"ano": 2026, "camadas": ["csv", "bu"], "ufs": ["MG"], "turnos": [1]}'
```

Acompanhe o progresso:

```bash
curl http://localhost:8080/api/carga/status
curl http://localhost:8080/api/carga/execucoes/1     # detalhe de uma execucao
```

O status mostra execuções, inventário por camada/estado e rejeitados recentes.

Além das tabelas de controle, cada etapa da carga emite logs de aplicação:
início da execução (com ano/turnos/camadas/UFs e total de arquivos), início e
fim de cada camada, início/conclusão de cada arquivo com progresso
`concluidos/total`, downloads iniciados/retomados/concluídos e erros com
stack trace (falha HTTP, checksum divergente, espaço em disco insuficiente,
falha de ingestão). Os logs vão para o console e para
`./logs/urnas-analise.log` (com rotação de 50 MB, 14 dias e teto de 2 GB),
configuráveis pelas variáveis `LOG_LEVEL` e `LOG_FILE`. Para ver a carga
acontecendo em tempo real:

```bash
tail -f logs/urnas-analise.log
```

Quais tabelas cada etapa popula, e por quê, está detalhado na seção 5.

## 5. Tabelas populadas pela carga

Todas as tabelas abaixo são criadas pelas migrações Flyway (V1 a V9) na
primeira execução. A carga é idempotente por arquivo: antes de gravar, cada
ingestor apaga as linhas daquele `arquivo_id` e reinsere, e a gravação de
boletins usa upsert por chave natural, então reexecutar um arquivo nunca
duplica dados.

### Controle da carga (atualizadas em toda execução)

| Tabela | Quando é atualizada | Por quê |
|---|---|---|
| `carga_arquivo` | catálogo (`/api/carga/catalogo/atualizar`) e a cada mudança de estado na execução | Inventário dos recursos do CKAN (um por `resource_id`, com camada/tipo/UF/turno classificados). O estado (`DESCOBERTO → BAIXADO → INGERIDO`/`ERRO`) é o mecanismo de retomada: a execução pula o que já está ingerido. |
| `carga_execucao` | início e fim de cada carga | Uma linha por execução, com camadas/UFs/turnos, contadores de progresso e estado final (`CONCLUIDA`, `PARADA`, `CONCLUIDA_COM_ERROS`, `ABORTADA`) — é o que `/api/carga/status` e `/api/carga/execucoes/{id}` exibem. O índice único parcial `uq_carga_execucao_unica_ativa` (V9) impede duas execuções `EXECUTANDO` ao mesmo tempo, em qualquer quantidade de instâncias da aplicação. |
| `carga_checkpoint` | após a ingestão confirmada de cada arquivo | Checkpoint por arquivo gravando o contexto pós-ingestão; complementa a retomada. |
| `carga_metadado` | durante a ingestão | Guarda cabeçalhos CSV detectados e resumos por arquivo (boletins/votos/linhas/entradas), permitindo auditoria sem reler os zips. |
| `carga_rejeitado` | quando uma linha/entrada não pode ser ingerida | Registra rejeições defensivas com motivo (`zip-sem-csv`, `linha-bweb-sem-chave`, `bu-json-estrutura-nao-mapeada`, `rdv-sem-momentos-reconhecidos` etc.) para inspeção posterior sem interromper a carga. |

### Camadas de dados (tabelas escritas por tipo de arquivo ingerido)

| Camada/recurso | Tabelas populadas | Por quê |
|---|---|---|
| `csv` — votação por seção | `bruto_votacao_secao` | Fonte canônica da votação apurada por votável/seção/cargo. Alimenta dimensões, `mv_resumo_cargo_uf` e todas as rotinas de conferência. |
| `csv` — candidato por munzona | `bruto_votacao_candidato_munzona` | Votação por candidato em município/zona; base de `mv_resumo_candidato_munzona`, da dimensão `candidato` e da conferência seção × munzona. |
| `csv` — partido por munzona | `bruto_votacao_partido_munzona` | Votação agregada por partido; origem da dimensão `partido`. |
| `csv` — detalhe por seção | `bruto_detalhe_votacao_secao` | Aptos/comparecimento/abstenções/brancos/nulos por seção; usado pela sanidade (comparecimento e votos vs. aptos), pelas dimensões `secao`/`aptos` e por `mv_resumo_comparecimento`. |
| `csv` — detalhe por munzona | `bruto_detalhe_votacao_munzona` | Mesmos totais agregados por município/zona; comparado com o detalhe por seção na checagem `munzona-inconsistente`. |
| `csv` — totalização | `bruto_relatorio_totalizacao`, `bruto_historico_totalizacao` | Relatórios/histórico de totalização preservados com a linha original em `payload` jsonb para rastreabilidade. |
| `correspondencia` | `bruto_correspondencia` | Correspondências esperadas/efetivadas por urna de contingência; a rotina `logs-correspondencias` examina os payloads buscando cenários não efetivados. |
| `gedai` | `bruto_gedai_log` | Logs de preparação das urnas (Gedai), preservados em payload para consulta e rastreabilidade. |
| `bu` (zips bweb) | `boletim_urna`, `bu_voto` | Segunda origem da votação: o que cada urna transmitiu. `boletim_urna` tem uma linha por urna/seção/turno (serial, hash do BU e totais); `bu_voto` guarda os votos por cargo/votável vinculados ao boletim. É a origem de `mv_resumo_bu_cargo_uf` e do cruzamento CSV × BU. |
| `transmitidos` — entradas `log` | `urna_log_evento`, `urna_log_resumo` | Eventos individuais de log da urna e o resumo pré-agregado por urna (total de eventos/erros); alimentam as checagens `urna-com-erros` e `evento-anomalo`. |
| `transmitidos` — entradas `rdv`/`vota` | `rdv_metrica_urna` | Métricas agregadas por urna/cargo extraídas do RDV/VOTA (total de votos, primeiro/último voto, duração, histograma de intervalos e votos por minuto). O bruto do RDV não é retido (economia de disco); a tabela alimenta a checagem `rdv-intervalo-suspeito`. |
| `transmitidos` — entradas `bu` (JSON) | apenas `carga_metadado`/`carga_rejeitado` | Extração defensiva: a estrutura dos JSONs varia entre eleições, então registra contagem/estrutura para inspeção. A cobertura completa do BU vem da camada `bu` (bweb, tabular e completa). |

### Tabelas derivadas (atualizadas ao fim da carga e pelos endpoints de resumo/análise)

| Tabela | Quem atualiza | Por quê |
|---|---|---|
| `partido`, `candidato`, `municipio`, `zona`, `secao`, `aptos` | `DimensaoService.reconstruir`, executado automaticamente quando a carga conclui sem parada | Dimensões normalizadas derivadas das brutas (truncadas e reinseridas a cada reconstrução). Permitem navegação analítica por candidato/município/seção sem agregações repetidas. |
| Visões materializadas `mv_resumo_cargo_uf`, `mv_resumo_candidato_munzona`, `mv_resumo_comparecimento`, `mv_resumo_bu_cargo_uf`, `mv_resumo_origem` | `POST /api/resumo/atualizar` (executado ao fim da carga concluída, antes das rotinas de análise e na geração de relatório) | Agregados consultáveis pelos endpoints `/api/resumo/*`; `mv_resumo_origem` já materializa o cruzamento CSV × BU com a coluna `diferenca_csv_bu`. |
| `analise_achado` | `POST /api/analise/{rotina}/executar` | Cada rotina apaga os achados anteriores dela mesma e reinsere os recalculados; é a tabela lida por `/api/analise/achados`. |
| `relatorio` | `POST /api/relatorios/gerar` | Registro do consolidado com os caminhos dos artefatos `relatorio.json`, `achados.csv` e `index.html` gravados em `reports/{id}/`. |

Notas de ordem e dependências:

- o catálogo precede tudo (a execução lê `carga_arquivo`);
- a ordem padrão das camadas (`csv → correspondencia → gedai → bu → transmitidos`) existe porque dimensões, MVs e rotinas derivam das brutas, e `mv_resumo_origem` só faz sentido com CSV e BU carregados;
- cargas **parciais** (por camada/UF/turno), paradas e retomadas não reconstroem dimensões nem refazem as MVs automaticamente: chame `POST /api/resumo/atualizar` (e, se necessário, recarregue a camada `csv` completa antes de uma reconstrução de dimensões) para os resumos refletirem o estado atual.

### O que cada escopo de reinicialização apaga

| Escopo | Apaga | Preserva |
|---|---|---|
| `camada` | Linhas das tabelas de dados (`bruto_*`, `boletim_urna`, `bu_voto`, `urna_log_*`, `rdv_metrica_urna`) cujo `arquivo_id` pertence à camada+ano; checkpoints/metadados/rejeitados desses arquivos; reseta os respectivos `carga_arquivo` para `DESCOBERTO` | Dados de outras camadas, dimensões, MVs, `analise_achado` e `relatorio`. As MVs ficam obsoletas até o próximo `/api/resumo/atualizar`. |
| `eleicao` | `truncate` de todas as tabelas de dados, dimensões, `analise_achado` e `relatorio`; checkpoints/metadados/rejeitados e as linhas de `carga_arquivo`/`carga_execucao` do ano | Arquivos HTML/JSON/CSV já gerados em `reports/` permanecem no disco (as linhas de `relatorio` são truncadas, mas os arquivos não são apagados). |

## 6. Parar e retomar

```bash
curl -X POST http://localhost:8080/api/carga/parar      # parada cooperativa
curl -X POST http://localhost:8080/api/carga/retomar -H 'Content-Type: application/json' -d '{"ano": 2026}'
```

A parada é cooperativa: o arquivo em curso termina e nada é baixado duas
vezes. A retomada pula tudo que já está `INGERIDO`/`BAIXADO` e continua pelos
`DESCOBERTO`. Paradas, retomadas e cargas parciais não reconstroem dimensões
nem MVs (ver seção 5); a reconstrução acontece apenas quando a carga conclui
sem parada.

## 7. Reiniciar (escopo camada ou eleição inteira)

Reiniciar exige confirmação explícita; apaga dados e checkpoints do escopo e
recria o estado inicial (detalhe do que cada escopo apaga na seção 5):

```bash
# apenas uma camada
curl -X POST http://localhost:8080/api/carga/reiniciar \
  -H 'Content-Type: application/json' \
  -d '{"confirmar": true, "escopo": "camada", "camada": "csv", "ano": 2026}'

# tudo da eleição
curl -X POST http://localhost:8080/api/carga/reiniciar \
  -H 'Content-Type: application/json' \
  -d '{"confirmar": true, "escopo": "eleicao", "ano": 2026}'
```

## 8. Resumos e análise

```bash
curl -X POST http://localhost:8080/api/resumo/atualizar
curl 'http://localhost:8080/api/resumo/cargo-uf?uf=MG&turno=1'
curl 'http://localhost:8080/api/resumo/candidato-munzona?uf=MG&limite=20'
curl 'http://localhost:8080/api/resumo/comparecimento?uf=MG'
curl 'http://localhost:8080/api/resumo/origem?uf=MG'      # CSV vs BU por cargo
curl http://localhost:8080/api/resumo/cobertura

curl -X POST http://localhost:8080/api/analise/conferencia-totais/executar
curl -X POST http://localhost:8080/api/analise/sanidade/executar
curl -X POST http://localhost:8080/api/analise/logs-correspondencias/executar
curl -X POST http://localhost:8080/api/analise/perfil-estatistico/executar
curl 'http://localhost:8080/api/analise/achados?rotina=sanidade&limite=100'
```

## 9. Gerar relatórios (JSON + CSV + HTML)

```bash
curl -X POST 'http://localhost:8080/api/relatorios/gerar?escopo=2026-completo'
curl http://localhost:8080/api/relatorios
```

Cada relatório cria uma pasta `reports/{id}/` com `relatorio.json`,
`achados.csv` e `index.html`. O HTML é servido pela própria aplicação:

```
http://localhost:8080/relatorios/arquivos/{id}/index.html
```

## 10. Estratégia de disco (menos de 100 GB livres)

- Ingestão **streaming direto do zip**: nada é descompactado em disco;
- downloads em `.part` com rename atômico e verificação sha512;
- por padrão `urna.manter-zips=false`: o zip é removido após ingestão
  confirmada (`staging/` mantém apenas o arquivo em curso);
- marca d'água de disco `urna.marca-agua-bytes` (padrão 10 GB livres): novos
  downloads são bloqueados quando o livre cai abaixo do limite, marcando os
  arquivos pendentes com erro `espaco-em-disco-insuficiente` para retomada
  posterior (a execução continua pelos arquivos já baixados);
- camadas podem ser carregadas separadamente quando o disco apertar: comece
  por `csv`, depois `bu`, `transmitidos`; RDV/VOTA entram pelos pacotes
  transmitidos e geram apenas métricas agregadas;
- a ordem de camadas é configurável em `urna.ordem-camadas`.

## 11. Suítes de teste

```bash
mvn test          # unitários (classificador, métricas RDV, regras de sanidade)
mvn verify         # + integração com Testcontainers (Postgres dedicado por suíte)
```

As suítes integradas cobrem migrações, ingestão CSV idempotente, BU bweb,
download retomável com checksum/marca d'água e a rotina de conferência de
totais com dados consistentes e divergentes.
