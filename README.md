# LedgerPay

[![CI](../../actions/workflows/ci.yml/badge.svg)](../../actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot 3.5](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791)
![Kafka](https://img.shields.io/badge/Apache%20Kafka-4.3-231F20)
![Angular 22](https://img.shields.io/badge/Angular-22-DD0031)

API de pagamentos com **razão contábil de partidas dobradas** (double-entry ledger), construída para lidar com os problemas que aparecem em sistemas financeiros reais: **transferências concorrentes, requisições repetidas, consistência de saldo e entrega confiável de eventos**.

> Toda movimentação gera exatamente dois lançamentos (um débito e um crédito). A soma de todos os lançamentos de uma moeda é sempre zero, e isso é verificado continuamente.

| Painel do Lucas | Extrato com partidas dobradas |
|---|---|
| ![Painel do Lucas com contas em BRL e USD](docs/screenshots/dashboard-lucas.png) | ![Extrato da conta BRL do Lucas](docs/screenshots/statement-lucas.png) |
| **Notificações da Camila (via Kafka)** | **Notificações do Lucas** |
| ![Painel da Camila com as notificações abertas](docs/screenshots/dashboard-camila.png) | ![Notificações do Lucas](docs/screenshots/notifications-lucas.png) |

<details>
<summary>Login e versão mobile</summary>

| Login | Mobile |
|---|---|
| ![Tela de login](docs/screenshots/login.png) | <img src="docs/screenshots/mobile-lucas.png" alt="Painel no celular" width="300"> |

</details>

---

## O que este projeto demonstra

| Problema real | Solução implementada |
|---|---|
| Dois pedidos simultâneos debitando a mesma conta (*lost update*, saldo negativo) | `SELECT ... FOR UPDATE` com **ordenação determinística de locks** (evita deadlock A→B / B→A) + `@Version` + `CHECK` constraint no banco |
| Cliente reenvia a requisição após timeout e é cobrado duas vezes | **Idempotency-Key** com fingerprint SHA-256 do payload; duplicatas concorrentes resolvidas por `UNIQUE` constraint |
| Evento "transferência concluída" se perde ou é publicado para uma transação que fez rollback | **Transactional Outbox** + relay com `FOR UPDATE SKIP LOCKED` (escala horizontalmente) publicando no **Kafka** (`acks=all`, producer idempotente) |
| Kafka entrega a mesma mensagem duas vezes (*at-least-once*) | **Consumidor idempotente**: deduplicação por id do evento + `UNIQUE` no banco; retry com backoff exponencial e **dead letter topic** |
| Usuário precisa recarregar a página para ver que recebeu dinheiro | **Server-Sent Events**: a notificação e o novo saldo aparecem em menos de 1 s; reconexão automática com backoff exponencial e recarga do histórico |
| Script disparando transferências em loop, ou robô testando senhas | **Rate limiting por usuário** com token bucket (Bucket4j): orçamento separado para movimentar dinheiro, para o resto da API e para tentativas de login por e-mail; buckets no **PostgreSQL**, compartilhados por todas as réplicas; `429` com `Retry-After` |
| Token de acesso roubado vale por muito tempo; trocar a chave de assinatura desloga todo mundo | **Access token de 15 min (RS256)** renovado por **refresh token rotativo**: cada um vale uma vez, e reutilizar um já usado **revoga a sessão inteira**; chaves de assinatura **trocadas todo dia sem derrubar ninguém** e publicadas em **JWKS** |
| Usuário clica de novo em "Transferir" depois de um timeout | O front **reaproveita a mesma Idempotency-Key** no retry e só gera outra quando os dados mudam |
| Transferir de uma conta em reais para uma em dólares sem "criar" ou "sumir" dinheiro no ledger | **Câmbio com contas de posição FX**: a transferência gera 4 lançamentos (cliente → FX-BRL, FX-USD → cliente), então débitos e créditos fecham em zero **em cada moeda**; cotação gravada na transferência; arredondamento *half-even*; o cliente envia a cotação que viu e recebe `409` se ela mudou |
| Erros de arredondamento com `double` | Valores em **unidades mínimas (`long`)**, `Math.addExact` contra overflow, validação de casas decimais por moeda (ISO-4217) |
| Saldo em cache divergir do histórico | **Verificação de integridade** agendada + endpoint admin + métrica `ledgerpay.ledger.healthy` para alertas |
| Arquitetura que se degrada com o tempo | Regras de camadas **testadas com ArchUnit** (o build falha se alguém violar) |

## Stack

- **Java 21**: records, sealed classes, pattern matching em `switch`, virtual threads
- **Spring Boot 3.5**: Web, Data JPA, Security (OAuth2 Resource Server / JWT RS256 com JWKS), Validation, Actuator
- **PostgreSQL 17** + **Flyway** (migrations versionadas, `ddl-auto=validate`)
- **Apache Kafka** (Spring Kafka): eventos de transferência e notificações assíncronas
- **Bucket4j**: rate limiting com token bucket guardado no PostgreSQL (ou em memória)
- **Server-Sent Events** (`SseEmitter`): notificações em tempo real, enviadas só depois do commit (`@TransactionalEventListener`)
- **Angular 22**: standalone components, signals, controle de fluxo `@if/@for`, interceptors funcionais, lazy loading
- **Micrometer + Prometheus**: métricas de negócio (transferências por resultado, latência p50/p95/p99, outbox pendente)
- **OpenAPI / Swagger UI**
- **Testes (backend)**: JUnit 5, Mockito, AssertJ, MockMvc, Embedded Kafka, Testcontainers, ArchUnit, Awaitility, JaCoCo com quality gate
- **Testes (frontend)**: Vitest + TestBed + HttpTestingController
- **Testes end-to-end**: Playwright contra a stack completa no Docker, rodando no CI a cada push
- **Docker** multi-stage com layered jar e usuário não-root, **GitHub Actions** CI

## Arquitetura

```mermaid
flowchart LR
    Client([Angular SPA]) -->|"JWT + refresh token"| Nginx[nginx<br/>SPA + proxy]
    Nginx --> Web
    Nginx -. "SSE: notificação em tempo real" .-> Client
    Others([outros serviços]) -->|"/.well-known/jwks.json"| Nginx

    subgraph LedgerPay
        Web[web<br/>Controllers, stream SSE,<br/>filtro de rate limit,<br/>RFC 9457 Problem Details]
        App[application<br/>Transfer, Account, Auth,<br/>Notification, ExchangeRate,<br/>LedgerIntegrity]
        Domain[domain<br/>Money, Account, Transfer,<br/>LedgerEntry, ExchangeRate,<br/>RefreshToken]
        Persistence[persistence<br/>Spring Data repositories]
        Infra[infrastructure<br/>JWT RS256 + JWKS, rotação de chaves,<br/>Outbox relay, Kafka, Bucket4j]

        Web --> App
        App --> Domain
        App --> Persistence
        App -. portas .-> Ports{{DomainEventRecorder<br/>TokenIssuer<br/>RateLimiter}}
        Infra -. implementa .-> Ports
    end

    Persistence --> DB[(PostgreSQL<br/>ledger, outbox, sessões,<br/>chaves, rate limit)]
    Infra --> DB
    Infra -->|at-least-once| Broker[[Kafka<br/>ledgerpay.transfers]]
    Broker -->|consumidor idempotente| Infra
    Prom[Prometheus] -->|/actuator/prometheus| Web
```

- `domain` não depende de Spring (apenas anotações JPA), garantido por teste.
- `application` usa **portas** (`DomainEventRecorder`, `TokenIssuer`, `RateLimiter`) e não conhece JWT, outbox nem Bucket4j.
- `web` só conversa com a camada de aplicação, nunca com repositórios.

### Fluxo de uma transferência

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente
    participant API as TransferController
    participant S as TransferService
    participant DB as PostgreSQL

    C->>API: POST /api/transfers (Idempotency-Key: K)
    API->>S: execute(command)
    S->>DB: busca transferência (usuário, K)
    alt já existe com mesmo payload
        S-->>C: 200 OK + Idempotent-Replayed: true
    else nova
        S->>DB: BEGIN
        S->>DB: SELECT conta menor id FOR UPDATE
        S->>DB: SELECT conta maior id FOR UPDATE
        S->>S: valida dono, moeda e saldo
        S->>DB: INSERT transfer (UNIQUE usuário+K)
        S->>DB: UPDATE saldos + INSERT 2 ledger_entries
        S->>DB: INSERT outbox_event
        S->>DB: COMMIT
        S-->>C: 201 Created
    end
    Note over DB: OutboxRelay publica no Kafka (SKIP LOCKED)<br/>e o consumidor gera as notificações
```

### Modelo de dados

```mermaid
erDiagram
    USERS ||--o{ ACCOUNTS : possui
    ACCOUNTS ||--o{ LEDGER_ENTRIES : tem
    TRANSFERS ||--|{ LEDGER_ENTRIES : "gera 2"
    TRANSFERS ||--o| OUTBOX_EVENTS : publica
    ACCOUNTS {
        uuid id PK
        varchar type "CUSTOMER | SYSTEM"
        varchar currency
        bigint balance_minor "CHECK >= 0 para CUSTOMER"
        bigint version
    }
    TRANSFERS {
        uuid id PK
        varchar kind "DEPOSIT | TRANSFER"
        bigint amount_minor
        varchar idempotency_key "UNIQUE por usuário"
        varchar request_hash "SHA-256"
    }
    LEDGER_ENTRIES {
        uuid id PK
        varchar direction "DEBIT | CREDIT"
        bigint amount_minor
        bigint balance_after_minor
    }
```

Depósitos são lançados contra uma **conta de liquidação do sistema** (`SYSTEM`), que pode ficar negativa: ela representa o dinheiro que entrou de fora. Assim, até depósitos respeitam a partida dobrada.

## Como rodar

**Com Docker (front + API + PostgreSQL + Kafka + Prometheus):**

```bash
docker compose up --build
```

- Aplicação web: http://localhost:4200
- Kafka UI: http://localhost:8090
- Swagger UI: http://localhost:8080/swagger-ui.html
- Métricas: http://localhost:8080/actuator/prometheus
- Prometheus: http://localhost:9090
- Admin criado no boot: `admin@ledgerpay.dev` / `admin-password`

**Local (precisa de um PostgreSQL em `localhost:5432`):**

```bash
./mvnw spring-boot:run
```

Sem Kafka, os eventos vão para o log (`EVENTS_PUBLISHER=log`, o padrão). Para usar Kafka, defina `EVENTS_PUBLISHER=kafka` e `KAFKA_BOOTSTRAP_SERVERS`.

**Front em modo desenvolvimento** (o proxy encaminha `/api` para `localhost:8080`):

```bash
cd frontend
npm install
npm start
```

### Dados de demonstração

Com a aplicação rodando, este script cria dois usuários fictícios, contas, depósitos e transferências entre eles (é o cenário das capturas de tela acima):

```bash
./scripts/seed-demo.sh
```

| Usuário | Senha |
|---|---|
| `lucas@example.com` | `lucas-password` |
| `camila@example.com` | `camila-password` |

O script pode ser executado de novo sem duplicar dados. Exemplos de requisições avulsas em [`docs/requests.http`](docs/requests.http).

## Testes

```bash
./mvnw verify                                  # backend: unitários, integração e quality gate
cd frontend && npx ng test --watch=false       # frontend
```

**End-to-end** (com a stack rodando via `docker compose up`):

```bash
cd frontend
npx playwright install chromium   # só na primeira vez
npm run e2e                       # relatório: npm run e2e:report
```

O build **falha se a cobertura cair abaixo de 85% das linhas ou 70% dos branches** (JaCoCo, somando testes unitários e de integração).

| Suíte | O que cobre |
|---|---|
| `MoneyTest`, `AccountTest` | Regras de domínio: precisão por moeda, overflow, saldo negativo, moedas diferentes |
| `TransferServiceTest` (Mockito) | Ordem dos locks, replay idempotente, corrida de duplicatas, autorização e métricas, sem banco |
| `AuthServiceTest`, `AccountServiceTest`, `NotificationServiceTest`, `OutboxRelayTest` (Mockito) | Login resistente a timing attack, rotação e reuso de refresh token, isolamento de contas, consumidor idempotente, falha isolada no relay |
| `TransferFlowIT` | Fluxo completo via HTTP: auth, depósito, transferência, extrato, idempotência, autorização, validação, outbox |
| `ConcurrentTransfersIT` | **100 transferências simultâneas em sentidos opostos** sem deadlock nem perda; **30 saques concorrentes** sem estourar o saldo; **20 requisições duplicadas simultâneas** executadas uma única vez |
| `NotificationStreamIT` | Stream SSE: a notificação chega ao usuário conectado, não vaza para outros usuários e exige autenticação |
| `KafkaEventsIT` | Pipeline assíncrono com **Kafka embutido**: transferência → outbox → tópico → consumidor → notificações; reentrega do mesmo evento não duplica |
| `RateLimitingIT`, `Bucket4jRateLimiterTest` | `429` com `Retry-After`, cabeçalhos `X-RateLimit-*` e corpo RFC 9457; orçamentos separados por usuário e por tipo de requisição; bloqueio de login por e-mail **antes** do BCrypt; recarga do bucket com relógio simulado; *fail-open* se o armazenamento cair |
| `ExchangeRateTest`, `CurrencyConversionIT` | Conversão com arredondamento *half-even*, valor que viraria zero recusado, 4 lançamentos pelas contas FX, cotação alterada → `409` sem mover dinheiro, só admin altera cotação, **50 conversões simultâneas em sentidos opostos** sem deadlock e com o ledger fechando em cada moeda |
| `RefreshTokenIT` | Rotação do refresh token, **reuso revoga a sessão inteira** (inclusive o token que o usuário legítimo acabou de receber), logout, só o hash fica no banco, **8 refreshes simultâneos com o mesmo token: só 1 passa** |
| `SigningKeyRotationIT`, `KeyEncryptorTest` | Rotação de chaves com **relógio controlado**: a chave nova aparece no JWKS antes de assinar, tokens da chave anterior continuam válidos até expirar e só então ela é removida; token assinado por chave desconhecida recusado; **6 instâncias rotacionando ao mesmo tempo criam uma única chave**; JWKS sem parte privada; chave privada cifrada com AES-GCM no banco |
| `PostgresIT` | Migrations, fluxo real, **conversão de moeda**, **refresh tokens** e **buckets de rate limiting** em PostgreSQL via Testcontainers, incluindo a limpeza dos expirados (roda no CI) |
| `ArchitectureTest` | Fronteiras entre camadas e ausência de ciclos de pacotes |
| E2E (Playwright) | Cadastro e login; depósito, transferência e extrato pela tela; saldo insuficiente; validação; **tentativas seguidas de senha bloqueadas mesmo com a senha certa**; **conversão BRL → USD com prévia e cotação**; **sessão renovada sozinha com access token expirado ou adulterado**; logout revoga o refresh token no servidor; JWKS publicado pelo nginx; **resposta perdida na rede + novo clique sem cobrança em dobro**; **dois navegadores vendo o dinheiro chegar em tempo real** (Kafka + SSE); layout no celular sem rolagem horizontal |
| Front (Vitest) | Interceptor JWT com renovação antes de expirar e retry único após `401`, **um só refresh para requisições simultâneas**, sessão, tradução de erros, reaproveitamento da Idempotency-Key no retry, parser SSE com eventos quebrados entre pacotes, central de notificações |

Relatório de cobertura: `target/site/jacoco/index.html`.

## API

| Método | Rota | Descrição |
|---|---|---|
| `POST` | `/api/auth/register` | Cria usuário |
| `POST` | `/api/auth/login` | Retorna access token (JWT RS256, 15 min) e refresh token (7 dias) |
| `POST` | `/api/auth/refresh` | Troca o refresh token por um par novo; o antigo deixa de valer |
| `POST` | `/api/auth/logout` | Revoga a sessão do refresh token (sempre `204`) |
| `GET` | `/.well-known/jwks.json` | Chaves públicas que validam os access tokens |
| `POST` | `/api/accounts` | Abre conta (BRL, USD, EUR) |
| `GET` | `/api/accounts` | Lista minhas contas |
| `GET` | `/api/accounts/{id}` | Detalhe e saldo |
| `GET` | `/api/accounts/{id}/statement` | Extrato paginado |
| `POST` | `/api/accounts/{id}/deposits` | Depósito (requer `Idempotency-Key`) |
| `POST` | `/api/transfers` | Transferência (requer `Idempotency-Key`); converte se a conta de destino for de outra moeda |
| `GET` | `/api/exchange-rates` | Cotações atuais |
| `PUT` | `/api/admin/exchange-rates/{base}/{quote}` | Cria ou altera uma cotação (ADMIN) |
| `GET` | `/api/notifications` | Notificações geradas a partir dos eventos do Kafka |
| `GET` | `/api/notifications/stream` | Stream SSE (`text/event-stream`) com cada notificação nova em tempo real |
| `POST` | `/api/notifications/read-all` | Marca todas como lidas |
| `GET` | `/api/admin/ledger/integrity` | Verificação dos invariantes contábeis (ADMIN) |

Erros seguem o padrão **RFC 9457 (Problem Details)** com um `code` estável:

```json
{
  "type": "https://ledgerpay.dev/problems/insufficient-funds",
  "title": "Unprocessable Entity",
  "status": 422,
  "detail": "Account 3f2c... has insufficient funds",
  "code": "insufficient-funds"
}
```

### Transferências entre moedas

O valor é sempre informado na moeda da conta de origem. Se a conta de destino for de outra moeda, o dinheiro passa pelas contas de posição de câmbio do banco:

| Lançamento | Conta | Valor |
|---|---|---|
| Débito | Conta BRL do cliente | R$ 50,00 |
| Crédito | FX-BRL (banco) | R$ 50,00 |
| Débito | FX-USD (banco) | US$ 9,00 |
| Crédito | Conta USD do destinatário | US$ 9,00 |

Assim o ledger continua fechando em zero em cada moeda, e o saldo das contas FX mostra a exposição cambial do banco. A resposta traz as duas pontas:

```json
{ "amount": 50.00, "currency": "BRL",
  "destinationAmount": 9.00, "destinationCurrency": "USD", "exchangeRate": 0.18, ... }
```

Cada direção tem sua própria cotação (BRL→USD não é o inverso de USD→BRL; a diferença é o spread). O front envia `expectedExchangeRate` com a cotação mostrada na prévia; se um admin alterou a cotação nesse meio tempo, a API responde `409 exchange-rate-changed` com a cotação nova, e nada é movimentado.

### Rate limiting

Cada usuário tem orçamentos independentes (token bucket: permite rajadas e recarrega aos poucos):

| Orçamento | Chave | Padrão | Aplica-se a |
|---|---|---|---|
| `payments` | id do usuário (JWT) | 20 por minuto | `POST /api/transfers`, `POST /api/accounts/{id}/deposits` |
| `api` | id do usuário (JWT) | 120 por minuto | demais rotas autenticadas |
| `login` | e-mail | 5 a cada 5 minutos | `POST /api/auth/login` |

Toda resposta autenticada traz `X-RateLimit-Limit` e `X-RateLimit-Remaining`. Ao estourar:

```http
HTTP/1.1 429
Retry-After: 59
Content-Type: application/problem+json

{"type":"https://ledgerpay.dev/problems/rate-limit-exceeded","status":429,
 "code":"rate-limit-exceeded","retryAfterSeconds":59, ...}
```

Os limites são configuráveis em `ledgerpay.rate-limit.*`. A métrica `ledgerpay_rate_limit_requests_total{policy,outcome}` mostra no Prometheus quanto foi aceito, recusado ou deixado passar por erro.

### Sessão: access token, refresh token e JWKS

O login devolve dois tokens:

```json
{ "accessToken": "eyJraWQiOiIyMDI2LTEyLTA5VDAwOjAwOjAwWiIsImFsZyI6IlJTMjU2In0...",
  "tokenType": "Bearer", "expiresIn": 900,
  "refreshToken": "q8Xz...", "refreshExpiresIn": 604800 }
```

- O **access token** é um JWT RS256 de 15 minutos. A API valida só a assinatura, sem consultar o banco.
- O **refresh token** é um valor aleatório de 256 bits. O banco guarda apenas o SHA-256 dele. Cada uso marca o token como usado e devolve um par novo da mesma "família" (a sessão). Se um token **já usado** aparecer de novo, duas pessoas têm a mesma cópia; a API não sabe qual é a legítima, então **revoga a família inteira** e as duas precisam fazer login.
- O front renova o access token **antes** de ele expirar e, se mesmo assim receber `401`, renova uma vez e repete a requisição. Requisições simultâneas compartilham **um único** refresh; se cada uma fizesse o seu, a segunda seria tratada como roubo.

**Rotação das chaves.** Todos os dias uma chave RSA nova é criada no banco, compartilhada por todas as instâncias (a chave privada é cifrada com AES-GCM usando `JWT_SECRET`). O `kid` no header do JWT diz qual chave verifica o token, e por isso a troca não desloga ninguém:

```mermaid
timeline
    00h00 : chave nova criada e publicada no JWKS : a chave anterior continua assinando
    00h05 : chave nova passa a assinar : tokens da anterior seguem válidos
    00h21 : último token da chave anterior expirou : chave anterior é removida
```

A espera de 5 min antes de assinar é maior que o intervalo em que cada instância recarrega as chaves (1 min) e que o cache do JWKS (60 s), então nenhuma instância ou serviço externo recebe um token assinado por uma chave que ainda não conhece. Quando várias instâncias rotacionam ao mesmo tempo, o `kid` é derivado do período (`2026-12-09T00:00:00Z`) e a chave primária faz só uma vencer. Tudo é configurável em `ledgerpay.jwt.*` (`ttl`, `rotation-interval`, `publish-delay`, `refresh-interval`) e `ledgerpay.auth.refresh-ttl`.

## Decisões de design

1. **Lock pessimista em vez de só otimista.** Em contas muito disputadas, o lock otimista gera tempestades de retry. `FOR UPDATE` serializa apenas as transações que tocam as mesmas contas; a ordenação por id torna deadlocks impossíveis. O `@Version` continua como rede de segurança.
2. **Saldo em cache + lançamentos imutáveis.** Ler o saldo é O(1); o histórico append-only permite auditoria e reconstrução. O job de integridade garante que os dois nunca divirjam silenciosamente.
3. **Idempotência no mesmo banco da transação.** A chave é gravada junto com a transferência, então não existe janela em que o dinheiro se moveu mas a chave não foi registrada (ou o contrário).
4. **Outbox em vez de publicar direto no broker.** Publicar dentro da transação acopla disponibilidade; publicar depois pode perder eventos. O outbox entrega *at-least-once*, e os consumidores deduplicam pelo id do evento.
5. **`long` em unidades mínimas.** Evita `double` e simplifica agregações SQL. `Math.addExact` transforma overflow em erro explícito.
6. **SSE em vez de WebSocket.** As notificações só vão do servidor para o cliente, então SSE basta: é HTTP comum, passa por proxies e tem reconexão simples. O front lê o stream com `fetch` em vez de `EventSource`, porque o `EventSource` não envia o header `Authorization` e o token na URL vazaria em logs. Limitação conhecida: as conexões ficam em memória, então com várias instâncias seria preciso um broadcast (Redis pub/sub ou um consumer group do Kafka por instância).

7. **Rate limiting por usuário, não por IP.** Atrás de NAT ou de uma rede corporativa, muitos usuários compartilham o mesmo IP, e um atacante troca de IP com facilidade. A chave é o `sub` do JWT, e o login usa o e-mail, porque ainda não há usuário autenticado. O login é verificado **antes** do BCrypt, então tentativas recusadas não gastam CPU. Os buckets ficam no PostgreSQL (`SELECT ... FOR UPDATE` por bucket) para valer em todas as réplicas sem adicionar Redis à stack; linhas ociosas são apagadas por um job com `SKIP LOCKED`. Se o armazenamento falhar, a requisição passa (*fail-open*) e a falha é contada: o rate limiting protege capacidade e não deve derrubar a API. Contrapartida conhecida: quem sabe o e-mail de alguém pode atrasar o login dessa pessoa por alguns minutos; o próximo passo seria combinar e-mail + IP e exigir CAPTCHA em vez de bloquear.

8. **Câmbio por contas de posição, não por "lançamento desbalanceado".** Um débito em BRL contra um crédito em USD quebraria o invariante "débitos = créditos" por moeda, e a verificação de integridade deixaria de servir. Com as contas FX, cada moeda fecha sozinha. As 4 contas são travadas na mesma ordem por id de sempre, o que mantém a garantia de não haver deadlock. A moeda de destino é lida antes do lock por uma projeção só com a coluna `currency`: ela nunca muda e, por ser projeção, não coloca a entidade no cache do Hibernate (a causa do bug corrigido no commit `4d005c0`). Limitação conhecida: as contas FX são linhas muito disputadas; em volume alto, o caminho seria dividi-las em várias contas por moeda.

9. **RS256 com chaves no banco, não HS256 com um segredo fixo.** Com HS256, quem valida o token também consegue emiti-lo, e trocar o segredo invalida todas as sessões de uma vez. Com RS256, outro serviço valida os tokens só com o JWKS público, e a rotação é gradual. As chaves ficam no PostgreSQL, e não em memória, porque cada instância geraria a sua e recusaria os tokens das outras. A chave privada é cifrada antes de ir para o banco: um backup vazado não permite emitir tokens. Os refresh tokens são guardados como hash pelo mesmo motivo. Contrapartidas conhecidas: o refresh token fica no `sessionStorage`, exposto a XSS (um cookie `httpOnly` resolveria isso, mas a API foi desenhada para bearer tokens, e a rotação com detecção de reuso limita o estrago); e a reutilização acidental, como duas abas duplicadas renovando ao mesmo tempo, encerra a sessão. É o preço de detectar roubo sem janela de tolerância. Num ambiente real, a chave mestra viria de um KMS (AWS KMS, Vault) em vez de uma variável de ambiente.
