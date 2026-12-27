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

## Testes

```bash
mvn test     # suíte unitária
mvn verify    # suíte integrada (Testcontainers: Postgres dedicado)
```

> A suíte integrada (`mvn verify`) exige o daemon do Docker ativo. Nesta
> máquina o serviço está instalado porém inativo; inicie-o com
> `sudo systemctl start docker` antes de rodar `mvn verify`. A suíte
> unitária já roda sem Docker e está verde.

## Camadas de carga

`csv` → `correspondencia` → `gedai` → `bu` → `transmitidos` (BU/LOG/RDV/VOTA).
Cada arquivo tem estado próprio (`DESCOBERTO/BAIXADO/INGERIDO/ERRO`),
checkpoint e idempotência por arquivo; zips podem ser descartados após
ingestão (`urna.manter-zips=false` por padrão) e há marca d'água de disco
(`urna.marca-agua-bytes`, padrão 10 GB livres).
