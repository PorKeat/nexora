VERSION ?= 0.1.0
LDFLAGS := -s -w -X github.com/nexora/nexora/cli/internal/cli.Version=$(VERSION)
BIN := bin/nexora
DIST := dist
GO := CGO_ENABLED=0 go

PLATFORMS := linux-amd64 linux-arm64 darwin-amd64 darwin-arm64 windows-amd64 windows-arm64

.PHONY: build test vet fmt check cross clean

## build: build the CLI for the host platform into bin/nexora
build:
	@mkdir -p $(dir $(BIN))
	$(GO) build -trimpath -ldflags "$(LDFLAGS)" -o $(BIN) ./cmd/nexora

## test: run all unit tests
test:
	go test ./...

## vet: run go vet
vet:
	go vet ./...

## fmt: format all Go sources
fmt:
	gofmt -w .

## check: format, vet, and test
check: fmt vet test

## cross: cross-compile static binaries for linux, darwin, and windows into dist/
cross:
	@mkdir -p $(DIST)
	@for platform in $(PLATFORMS); do \
		os=$${platform%-*}; arch=$${platform#*-}; \
		out=$(DIST)/nexora-$$os-$$arch; \
		if [ "$$os" = "windows" ]; then out=$$out.exe; fi; \
		echo "building $$out"; \
		CGO_ENABLED=0 GOOS=$$os GOARCH=$$arch go build -trimpath -ldflags "$(LDFLAGS)" -o $$out ./cmd/nexora || exit 1; \
	done

## clean: remove build artifacts
clean:
	rm -rf bin dist
