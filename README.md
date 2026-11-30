# Spring Boot Microservices & Kafka Workshop

## Navegación / Navigation

[Ver en español](#español) | [View in English](#english)

---

## <a name="español"></a>Español

### Objetivo

Workshop práctico de aprendizaje guiado para desarrollar backend empresarial con Java, Spring Boot, microservicios y Apache Kafka.

### Servicios

| Servicio | Responsabilidad |
|----------|-----------------|
| Order Service | Creación y ciclo de vida de pedidos |
| Inventory Service | Disponibilidad y reservas de stock |

### Fases del workshop

1. Entorno y preparación
2. Fundamentos de Spring Boot
3. Arquitectura de microservicios
4. Apache Kafka y mensajería basada en eventos
5. Consistencia distribuida: Outbox y Saga
6. Resiliencia y tolerancia a fallos
7. Observabilidad
8. Docker y Kubernetes
9. OpenShift
10. CI/CD e integración final

### Tecnologías

![Java 21](https://img.shields.io/badge/Java-21-orange?style=for-the-badge&logo=openjdk)
![Spring Boot 4.1.3](https://img.shields.io/badge/Spring%20Boot-4.1.3-green?style=for-the-badge&logo=spring)
![Maven](https://img.shields.io/badge/Maven-Build-red?style=for-the-badge&logo=apache-maven)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-DB-blue?style=for-the-badge&logo=postgresql)
![Flyway](https://img.shields.io/badge/Flyway-Migrations-purple?style=for-the-badge)
![Spring Data JPA](https://img.shields.io/badge/Spring%20Data-JPA-lightgrey?style=for-the-badge&logo=spring)
![Spring Security](https://img.shields.io/badge/Spring%20Security-Auth-darkred?style=for-the-badge&logo=spring)
![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-Events-black?style=for-the-badge&logo=apache-kafka)
![Testcontainers](https://img.shields.io/badge/Testcontainers-Testing-lightblue?style=for-the-badge)
![OpenAPI / Swagger](https://img.shields.io/badge/OpenAPI-Swagger-85EA2D?style=for-the-badge&logo=swagger)

### Ejecución local

1.  Infraestructura:

    ```powershell
    docker compose up -d
    ```

2.  Order Service, en una terminal:

    ```powershell
    cd modules\order-service
    .\mvnw.cmd spring-boot:run
    ```

3.  Inventory Service, en otra terminal:

    ```powershell
    cd modules\inventory-service
    .\mvnw.cmd spring-boot:run
    ```

Swagger: `http://localhost:8080/swagger-ui.html` y
`http://localhost:8081/swagger-ui.html`. Autenticación básica: `user` /
`password`. El compose crea `workshop` y `workshop_inventory`, y Kafka en
`9092`.

### Nota

Este repositorio es un workshop de aprendizaje. El código evoluciona de forma incremental.

---

## <a name="english"></a>English

### Objective

Practical guided-learning workshop to develop enterprise backend with Java, Spring Boot, microservices and Apache Kafka.

### Services

| Service | Responsibility |
|---------|----------------|
| Order Service | Order creation and lifecycle |
| Inventory Service | Stock availability and reservations |

### Workshop phases

1. Environment and preparation
2. Spring Boot fundamentals
3. Microservices architecture
4. Apache Kafka and event-based messaging
5. Distributed consistency: Outbox and Saga
6. Resilience and fault tolerance
7. Observability
8. Docker and Kubernetes
9. OpenShift
10. CI/CD and final integration

### Technologies

![Java 21](https://img.shields.io/badge/Java-21-orange?style=for-the-badge&logo=openjdk)
![Spring Boot 4.1.3](https://img.shields.io/badge/Spring%20Boot-4.1.3-green?style=for-the-badge&logo=spring)
![Maven](https://img.shields.io/badge/Maven-Build-red?style=for-the-badge&logo=apache-maven)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-DB-blue?style=for-the-badge&logo=postgresql)
![Flyway](https://img.shields.io/badge/Flyway-Migrations-purple?style=for-the-badge)
![Spring Data JPA](https://img.shields.io/badge/Spring%20Data-JPA-lightgrey?style=for-the-badge&logo=spring)
![Spring Security](https://img.shields.io/badge/Spring%20Security-Auth-darkred?style=for-the-badge&logo=spring)
![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-Events-black?style=for-the-badge&logo=apache-kafka)
![Testcontainers](https://img.shields.io/badge/Testcontainers-Testing-lightblue?style=for-the-badge)
![OpenAPI / Swagger](https://img.shields.io/badge/OpenAPI-Swagger-85EA2D?style=for-the-badge&logo=swagger)

### Running locally

1.  Infrastructure:

    ```powershell
    docker compose up -d
    ```

2.  Order Service, in one terminal:

    ```powershell
    cd modules\order-service
    .\mvnw.cmd spring-boot:run
    ```

3.  Inventory Service, in another terminal:

    ```powershell
    cd modules\inventory-service
    .\mvnw.cmd spring-boot:run
    ```

Swagger: `http://localhost:8080/swagger-ui.html` and
`http://localhost:8081/swagger-ui.html`. Basic auth: `user` / `password`.
Compose creates `workshop` and `workshop_inventory`, and Kafka on `9092`.

### Note

This repository is a learning workshop. Code evolves incrementally.