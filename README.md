# Maven Resolver HTTP Transport

A fork of Apache Maven Artifact Resolver's
[maven-resolver-transport-http](https://maven.apache.org/resolver/maven-resolver-transport-http/project-info.html),
rebased on **Maven Resolver 1.9.27** (Apache License 2.0).

Requires **Maven Resolver 1.9.x** and **Java 8+**.

## Differences from upstream `maven-resolver-transport-http` 1.9.27

- **Non-final public API:** `ConcordHttpTransporterFactory` and `HttpTransporter` are `public` and
  non-`final` so consumers can subclass or wrap them.
- **Explicit construction & `DefaultServiceLocator` support:** `ConcordHttpTransporterFactory` keeps a
  public no-arg constructor (with default `nexus2` and `x-checksum` extractors) alongside a
  `Map<String, ChecksumExtractor>` constructor, and `HttpTransporter` exposes both the two-argument
  `(RemoteRepository, RepositorySystemSession)` and three-argument
  `(Map<String, ChecksumExtractor>, RemoteRepository, RepositorySystemSession)` constructors.
  Note: this artifact does not ship a Sisu component index; register `ConcordHttpTransporterFactory`
  explicitly (e.g. via `DefaultServiceLocator` or manual instantiation).
- **`preemptiveAuth` via `AuthenticationContext`:** in addition to Maven Resolver's session property
  `aether.connector.http.preemptiveAuth[.<repoId>]`, preemptive HTTP Basic authentication can be
  enabled per repository by setting `"preemptiveAuth": "true"` on the repository's
  `AuthenticationContext`. Effective preemptive auth is the logical OR of both settings, and works on
  both default (80/443) and custom ports.
- **Null-credential guard:** `DeferredCredentialsProvider` skips `null` credential results instead of
  forwarding them to `BasicCredentialsProvider` (which throws `NullPointerException`), preventing
  failures when `preemptiveAuth` is set on an `AuthenticationContext` without a username.
- **No RFC 9457 (`application/problem+json`) / Gson dependency:** RFC 9457 problem-details parsing is
  intentionally omitted to avoid adding `com.google.code.gson:gson` to the runtime classpath and to
  preserve `HttpResponseException` error classification (`404`/`410` -> `ERROR_NOT_FOUND`), `412`
  resume fallback, and checksum-extractor retry behavior on `application/problem+json` error
  responses.
- **Independent of upstream `maven-resolver-transport-http`:** this artifact does not depend on
  `org.apache.maven.resolver:maven-resolver-transport-http`, avoiding duplicate transporter artifacts
  on consumer or Maven plugin classpaths.

## Behavior changes since 0.0.4 (inherited from Maven Resolver 1.9.x)

- **WebDAV probing is now opt-in:** `aether.connector.http.supportWebDav` defaults to `false`
  (previously `OPTIONS`/`MKCOL` were always sent before `PUT`).
- **Automatic retries on transient HTTP errors:** HTTP `429` and `503` responses are retried up to
  3 times with linear backoff (`5000 ms * attempt`, respecting `Retry-After` up to `intervalMax`).
- **Pooled connection age limit:** pooled connections expire at lease time after `connectionMaxTtl`
  (default `300` seconds) instead of living indefinitely.

## Idle connections and `connectionMaxTtl`

`PoolingHttpClientConnectionManager` is configured with `connectionMaxTtl` (default **300 seconds**,
matching Maven Resolver 1.9.x). `connectionMaxTtl` caps connection **age** and is enforced at
connection lease time (it is not an idle timer or background evictor): when a pooled connection is
older than the TTL at lease time, HttpClient closes it and opens a fresh connection instead of
reusing a flow that an intermediate NAT gateway, load balancer, or firewall may have silently
dropped.

If your deployment sits behind a middlebox with a shorter idle timeout (for example, 240 seconds),
set `-Daether.connector.http.connectionMaxTtl=<seconds>` below that timeout (e.g. `120`). Setting
`connectionMaxTtl <= 0` disables the TTL cap.

When a session configures a `RepositoryCache` and `aether.connector.http.cacheState` is enabled,
connection managers are shared across transporter instances via `GlobalState` (keyed by
`ConnMgrConfig`). Note that Maven Resolver does not automatically call `GlobalState.close()` at
session end.

## Configuration properties

| Property | Default | Scope | Notes |
|---|---|---|---|
| `aether.connector.http.connectionMaxTtl` | `300` (s) | Per-repo (`<prop>.<repoId>`) or global | Maximum pooled connection age enforced at lease (`<= 0` disables) |
| `aether.connector.http.maxConnectionsPerRoute` | `50` | Per-repo or global | Pool `maxTotal` is `2 * maxConnectionsPerRoute` |
| `aether.connector.http.reuseConnections` | `true` | Per-repo or global | `false` disables HTTP keep-alive reuse |
| `aether.connector.http.cacheState` | `true` | Global only | Shares `GlobalState` in `RepositoryCache` when present |
| `aether.connector.http.preemptiveAuth` | `false` | Per-repo or global | Also enabled via `AuthenticationContext` key `preemptiveAuth` |
| `aether.connector.http.preemptivePutAuth` | `true` | Per-repo or global | Sends Basic auth preemptively on HTTP PUT |
| `aether.connector.http.supportWebDav` | `false` | Per-repo or global | Opt-in WebDAV `OPTIONS`/`MKCOL` support for PUT |
| `aether.connector.http.expectContinue` | `true` | Per-repo or global | Sends `Expect: 100-continue` on entity-enclosing requests |
| `aether.connector.http.retryHandler.count` | `3` | Per-repo or global | Max retry attempts for I/O and configured service-unavailable codes |
| `aether.connector.http.retryHandler.interval` | `5000` (ms) | Per-repo or global | Linear backoff base interval for service-unavailable retries |
| `aether.connector.http.retryHandler.intervalMax` | `300000` (ms) | Per-repo or global | Cap on retry interval / `Retry-After` delay |
| `aether.connector.http.retryHandler.serviceUnavailable` | `429,503` | Per-repo or global | Comma-separated HTTP status codes retried with backoff |
| `aether.connector.http.retryHandler.name` | `standard` | Per-repo or global | `standard` or `default` Apache HttpClient retry handler |
| `aether.connector.http.retryHandler.requestSentEnabled` | `false` | Per-repo or global | Whether to retry after request was sent |
| `aether.connector.https.securityMode` | `default` | Per-repo or global | `default` or `insecure` (**warning:** `insecure` disables TLS certificate and hostname verification) |
| `aether.connector.https.cipherSuites` / `https.cipherSuites` | JVM default | Global or system property | Comma-separated TLS cipher suites |
| `aether.connector.https.protocols` / `https.protocols` | JVM default | Global or system property | Comma-separated TLS protocols |
| `aether.connector.http.followRedirects` | `true` | Per-repo or global | Enables HTTP redirect following (`LaxRedirectStrategy`) |
| `aether.connector.http.maxRedirects` | `5` | Per-repo or global | Maximum redirect hops |
| `aether.connector.bind.address` | none | Per-repo or global | Local bind address for outbound sockets |
| `aether.connector.http.useSystemProperties` | `false` | Per-repo or global | Calls `HttpClientBuilder.useSystemProperties()` |
| `aether.connector.connectTimeout` | `10000` (ms) | Per-repo or global | Socket connect and connection-request timeout |
| `aether.connector.requestTimeout` | `1800000` (ms) | Per-repo or global | Socket read (`SO_TIMEOUT`) timeout |
| `aether.connector.http.headers` | empty | Per-repo or global | Custom request headers map |
| `aether.connector.http.credentialEncoding` | `ISO-8859-1` | Per-repo or global | Charset for Basic/Digest credentials |
| `aether.connector.userAgent` | `Aether` | Global only | HTTP `User-Agent` header |

## Dependencies

- **Compile:** `maven-resolver-api`, `maven-resolver-spi`, `maven-resolver-util` (1.9.27),
  `org.apache.httpcomponents:httpclient` (4.5.14, excluding `commons-logging` and `commons-codec`),
  `org.apache.httpcomponents:httpcore` (4.4.16).
- **Runtime:** `commons-codec:commons-codec` (1.21.0), `org.slf4j:jcl-over-slf4j` (1.7.36).
- **Provided:** `org.slf4j:slf4j-api` (1.7.36), `javax.inject:javax.inject` (1, optional).
