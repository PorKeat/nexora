# syntax=docker/dockerfile:1

FROM golang:1.25-alpine AS build
ARG VERSION=0.1.0
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags "-s -w -X github.com/nexora/nexora/cli/internal/cli.Version=${VERSION}" -o /out/nexora ./cmd/nexora

FROM alpine:3.22
RUN apk add --no-cache ca-certificates && adduser -D -u 10001 nexora
COPY --from=build /out/nexora /usr/local/bin/nexora
USER nexora
ENTRYPOINT ["nexora"]
