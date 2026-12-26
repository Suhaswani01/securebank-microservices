# SecureBank - Digital Banking Platform

A Spring Boot microservices project that models the core of a retail bank: user accounts, deposits, withdrawals, transfers, payees, loans with EMI schedules, KYC and event-driven notifications. Every service has its own database, validates JWTs on its own, and runs from a single Docker Compose file.

## Tech stack

- Java 21, Spring Boot 3.3.4, Spring Cloud 2023.0.3 (Eureka, OpenFeign)
- Spring Security with JWT (jjwt 0.12.5, HS384), BCrypt password hashing
- PostgreSQL 16 (one database per service)
- Apache Kafka 3.8.0 (event-driven notifications)
- springdoc-openapi 2.6.0 (Swagger UI)
- Maven multi-module, Lombok, Docker and Docker Compose

## Architecture

| Service | Port | Database | Role |
|---|---|---|---|
| service-registry | 8761 | - | Eureka service discovery |
| auth-service | 8081 | banking_auth_db | Register, login, issues JWT |
| account-service | 8082 | banking_account_db | Accounts, balance, internal debit/credit |
| transaction-service | 8083 | banking_transaction_db | Deposit, withdraw, transfer, history, Kafka producer |
| beneficiary-service | 8084 | banking_beneficiary_db | Saved payees |
| loan-service | 8085 | banking_loan_db | Loans, EMI schedule, repayment |
| kyc-service | 8086 | banking_kyc_db | KYC submission and review |
| notification-service | 8087 | banking_notification_db | Stores notifications, Kafka consumer |

Key design points:

- **No shared code between services.** Each service is built and deployed on its own from one multi-stage Dockerfile.
- **Stateless JWT auth.** auth-service issues the token. Every other service validates it locally with the same secret. Claims: `sub` (email), `userId`, `role`, `iat`, `exp` (24 hours).
- **Service-to-service calls.** transaction-service calls account-service through OpenFeign on `/api/accounts/internal/**`. These endpoints require an `X-Internal-Key` header and are hidden from Swagger.
- **Events.** After a transfer, transaction-service publishes to the Kafka topic `transaction-events`. notification-service consumes it (consumer group `notification-group`) and stores a notification for the sender and the receiver.

```
Client --JWT--> any service
transaction-service --Feign + X-Internal-Key--> account-service
transaction-service --Kafka: transaction-events--> notification-service
```

## Security features

- JWT authentication on all endpoints except register and login
- Role-based access (`ROLE_CUSTOMER`, `ROLE_EMPLOYEE`, `ROLE_ADMIN`) with `@PreAuthorize` on staff endpoints
- Ownership checks: a user who asks for another user's account, transactions, loan or EMI schedule gets `404`, so the existence of the resource is not revealed
- Customers self-register and always get `ROLE_CUSTOMER`. The first admin is seeded from `ADMIN_EMAIL` and `ADMIN_PASSWORD`, and only an admin can create employee or admin accounts (`POST /api/auth/admin/users`)
- Internal endpoints protected by an API key (blank keys are rejected; internal endpoints are excluded from Swagger)
- Pessimistic locking on account balance updates, loan approval/rejection/EMI payment, and KYC review; unique constraint on `(userId, beneficiaryAccountNumber)`
- Idempotent ledger updates and validated refunds: replays must match account, operation type, and amount, and `compensate` verifies the original debit before refunding (including for non-active accounts)
- BigDecimal for all money values (validated to at most 2 decimal places)
- Email normalization on registration/login/admin seed and 10-digit mobile number validation on customer registration
- All secrets come from environment variables, nothing is hardcoded

## Getting started

### Prerequisites

- Docker Desktop
- Git

You do not need Java or Maven on your machine, the build runs inside Docker.

### 1. Clone and configure

```
git clone <your-repo-url>
cd <repo-folder>
```

Create a `.env` file in the project root and fill in the five values:

| Key | What to put |
|---|---|
| `DB_PASSWORD` | Any password for PostgreSQL |
| `JWT_SECRET` | A long random string (at least 48 random bytes, base64) |
| `INTERNAL_API_KEY` | A random key (24 bytes or more) |
| `ADMIN_EMAIL` | Email of the first admin user, created on the first start |
| `ADMIN_PASSWORD` | Password of the first admin user |

You can generate a random value with PowerShell:

```
powershell -c "$b=New-Object byte[] 48; (New-Object Security.Cryptography.RNGCryptoServiceProvider).GetBytes($b); [Convert]::ToBase64String($b)"
```

`.env` is git-ignored. Never commit it.

### 2. Start everything

```
docker compose up -d --scale ui=0
```

The first build takes a few minutes. Check that all containers are up:

```
docker compose ps -a
docker compose logs --tail 20 account-service
```

The demo UI container is disabled on purpose, which is why the command uses `--scale ui=0`.

The databases are created automatically on the first start by `docker/init-db.sql`. This script runs only when the PostgreSQL volume is created for the first time.

Ports exposed on your machine besides the services: PostgreSQL on `5433` (user `postgres`, password from `DB_PASSWORD`) and Kafka on `9092`.

Do not run `docker compose down -v`, it deletes the database volumes.

### 3. Open Swagger

| Service | URL |
|---|---|
| auth | http://localhost:8081/swagger-ui.html |
| account | http://localhost:8082/swagger-ui.html |
| transaction | http://localhost:8083/swagger-ui.html |
| beneficiary | http://localhost:8084/swagger-ui.html |
| loan | http://localhost:8085/swagger-ui.html |
| kyc | http://localhost:8086/swagger-ui.html |
| notification | http://localhost:8087/swagger-ui.html |

Eureka dashboard: http://localhost:8761

To call protected endpoints, log in on the auth Swagger, copy the token, click **Authorize** on the other service and paste the raw token (without the word `Bearer`).

## API overview

All endpoints need a Bearer token unless noted.

| Service | Endpoints |
|---|---|
| auth (no token) | `POST /api/auth/register`, `POST /api/auth/login` |
| auth (ADMIN) | `POST /api/auth/admin/users` (creates an EMPLOYEE or ADMIN user) |
| account | `POST /api/accounts`, `GET /api/accounts`, `GET /api/accounts/{id}`, `GET /api/accounts/{id}/balance`, `PUT /api/accounts/{id}/status` (EMPLOYEE/ADMIN) |
| transaction | `POST /api/transactions/deposit`, `/withdraw`, `/transfer` (optional `Idempotency-Key` header; must not end in `-DR`, `-CR`, or `-RF`), `GET /api/transactions/{accountId}/history` |
| beneficiary | `POST /api/beneficiaries`, `GET /api/beneficiaries`, `DELETE /api/beneficiaries/{id}` |
| loan | `POST /api/loans/apply` (KYC must be `VERIFIED`; rate is set by loan type `HOME`, `PERSONAL`, `EDUCATION`, `VEHICLE`; tenure 1-360), `GET /api/loans`, `GET /api/loans/pending` (EMPLOYEE/ADMIN), `GET /api/loans/{id}`, `PUT /api/loans/{id}/approve` and `/reject` (EMPLOYEE/ADMIN), `GET /api/loans/{id}/emi-schedule`, `POST /api/loans/{id}/pay-emi` with `{ "accountId": 1 }` |
| kyc | `POST /api/kyc/submit`, `GET /api/kyc/me` (document number masked), `GET /api/kyc/pending` (EMPLOYEE/ADMIN), `PUT /api/kyc/{id}/review` (EMPLOYEE/ADMIN, status `VERIFIED` or `REJECTED`) |
| notification | `GET /api/notifications/me` |

## Try it: end-to-end flow

Use the example values that Swagger shows for each request body.

1. Register two users on auth Swagger (`POST /api/auth/register`) and log in with both (`POST /api/auth/login`). Keep both tokens.
2. With user 1's token, create an account (`POST /api/accounts`) on account Swagger. Do the same for user 2.
3. With user 1's token, deposit into user 1's account (`POST /api/transactions/deposit`). Expect `201`.
4. With user 1's token, transfer to user 2's account (`POST /api/transactions/transfer`).
5. With user 2's token, call `GET /api/notifications/me`. A `MONEY_RECEIVED` notification appears. User 1 sees `MONEY_TRANSFERRED`.
6. Ownership check: with user 2's token, try to deposit into user 1's account. Expect `404`.
7. With user 1's token, submit KYC (`POST /api/kyc/submit`) and read it back (`GET /api/kyc/me`). Status is `PENDING`.
8. Role check: call `PUT /api/kyc/{id}/review` with a customer token. Expect `403`.
9. Log in as the seeded admin and create an employee with `POST /api/auth/admin/users` (`"role": "EMPLOYEE"`). Log in as the employee and review the KYC with status `VERIFIED`. Expect `200`.

## Running the tests

Unit tests (JUnit 5 and Mockito, 31 tests across 6 services) cover registration normalization, ledger idempotency and refund validation, transfer/ownership/inactive/insufficient-balance flows, zero-rate EMI and loan locking, KYC resubmission/review locking, and Kafka/internal-key guards. Running them needs Java 21 and Maven on your machine:

```
mvn -f auth-service/pom.xml test -Dtest=AuthServiceTest
mvn -f account-service/pom.xml test -Dtest=AccountServiceTest
mvn -f transaction-service/pom.xml test -Dtest=TransactionServiceTest
mvn -f loan-service/pom.xml test -Dtest=LoanServiceTest
mvn -f kyc-service/pom.xml test -Dtest=KycServiceTest
mvn -f notification-service/pom.xml test -Dtest=NotificationConsumerAndSecurityTest
```

## Known limitations

- **Kafka events cover transfers only.** Deposits and withdrawals publish no event. There is no outbox, and a retried Kafka message can store a second notification.
- **Notifications** are generated from transfers only. Account, loan and KYC events do not trigger notifications yet.
- **Saved beneficiaries are not checked during transfer.** Transfer still uses the receiver account id.
- **Transfer consistency.** Feign calls still run inside `@Transactional` methods; a full Saga/outbox pattern is not implemented yet.
- **Limited integration test coverage.** Unit tests cover 6 services (all except `beneficiary-service`). Full `@SpringBootTest` context tests require PostgreSQL, Kafka, and environment variables, and there is no CI/CD pipeline yet.
- **No API gateway.** Clients call each service directly on its own port.

## Roadmap

- Unit tests for `beneficiary-service` and end-to-end integration tests
- Saga/outbox pattern for distributed transfers and notifications
- Audit logs, CI/CD pipeline

## Project layout

```
service-registry/
auth-service/
account-service/
transaction-service/
beneficiary-service/
loan-service/
kyc-service/
notification-service/
docker/init-db.sql
docker-compose.yml
Dockerfile
.dockerignore
```