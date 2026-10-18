SHELL := /bin/sh
VERSION ?= 1.0.0

.PHONY: help up down logs ps test backend-test frontend-check cli-check cli-build cli-cross benchmark build compose-build k8s-render

help:
	@echo "Nexora targets:"
	@echo "  up             Build and start the full Docker Compose stack (backend + frontend + postgres)"
	@echo "  down           Stop the Compose stack"
	@echo "  logs           Follow Compose logs"
	@echo "  test           Run backend tests, frontend lint/typecheck/build, and CLI tests"
	@echo "  backend-test   Run Gradle unit + Testcontainers integration tests"
	@echo "  frontend-check Run ESLint, strict TypeScript check, and production Next.js build"
	@echo "  cli-check      gofmt check, go vet, and go test for the CLI"
	@echo "  cli-build      Build cli/bin/nexora for the host platform"
	@echo "  cli-cross      Cross-compile static binaries for Linux/macOS/Windows (amd64 + arm64)"
	@echo "  benchmark      Run scripts/benchmark.mjs against http://localhost:8080 (requires seeded-free API)"
	@echo "  k8s-render     Render deploy/k8s with kustomize to stdout"
	@echo "  up / down / logs / ps / build / compose-build"

up:
	docker compose up -d --build

down:
	docker compose down

logs:
	docker compose logs -f --tail=100

ps:
	docker compose ps

build:
	cd backend && ./gradlew --no-daemon bootJar
	cd frontend && npm run build
	cd cli && $(MAKE) build VERSION=$(VERSION)

compose-build:
	docker compose build

backend-test:
	cd backend && ./gradlew --no-daemon test

frontend-check:
	cd frontend && npm run lint && npm run typecheck && npm run build

cli-check:
	cd cli && test -z "$$(gofmt -l .)" && go vet ./... && go test ./... -count=1

cli-build:
	cd cli && $(MAKE) build VERSION=$(VERSION)

cli-cross:
	cd cli && $(MAKE) cross VERSION=$(VERSION)

test: backend-test frontend-check cli-check

benchmark:
	node scripts/benchmark.mjs > docs/performance-results.json

k8s-render:
	kubectl kustomize deploy/k8s
