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

Carga parcial para iteração rápida (por exemplo, só uma UF nos CSVs e no BU):

```bash
curl -X POST http://localhost:8080/api/carga/iniciar \
  -H 'Content-Type: application/json' \
  -d '{"ano": 2026, "camadas": ["csv", "bu"], "ufs": ["MG"], "turnos": [1]}'
```

Acompanhe o progresso:

```bash
curl http://localhost:8080/api/carga/status
```

O status mostra execuções, inventário por camada/estado e rejeitados recentes.

## 5. Parar e retomar

```bash
curl -X POST http://localhost:8080/api/carga/parar      # parada cooperativa
curl -X POST http://localhost:8080/api/carga/retomar -H 'Content-Type: application/json' -d '{"ano": 2026}'
```

A parada é cooperativa: o arquivo em curso termina e nada é baixado duas
vezes. A retomada pula tudo que já está `INGERIDO`/`BAIXADO` e continua pelos
`DESCOBERTO`.

## 6. Reiniciar (escopo camada ou eleição inteira)

Reiniciar exige confirmação explícita; apaga dados e checkpoints do escopo e
recria o estado inicial:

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

## 7. Resumos e análise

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

## 8. Gerar relatórios (JSON + CSV + HTML)

```bash
curl -X POST 'http://localhost:8080/api/relatorios/gerar?escopo=2026-completo'
curl http://localhost:8080/api/relatorios
```

Cada relatório cria uma pasta `reports/{id}/` com `relatorio.json`,
`achados.csv` e `index.html`. O HTML é servido pela própria aplicação:

```
http://localhost:8080/relatorios/arquivos/{id}/index.html
```

## 9. Estratégia de disco (menos de 100 GB livres)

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

## 10. Suítes de teste

```bash
mvn test          # unitários (classificador, métricas RDV, regras de sanidade)
mvn verify         # + integração com Testcontainers (Postgres dedicado por suíte)
```

As suítes integradas cobrem migrações, ingestão CSV idempotente, BU bweb,
download retomável com checksum/marca d'água e a rotina de conferência de
totais com dados consistentes e divergentes.
