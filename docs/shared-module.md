# Модуль `shared`

Путь: `shared/src/commonMain/kotlin/com/nothing/mobilevpn/shared/` (пакет `com.nothing.mobilecore.shared.*`). Тесты — `shared/src/commonTest`, запускаются как `:shared:testAndroidHostTest` (и `:shared:check` в CI).

## domain

### `VlessProfile`
`@Serializable data class`. Общие поля: `id`, `name`, `host`, `port`, `protocol` (`vless|vmess|trojan|shadowsocks`, по умолчанию `vless`), `sourceLink`, `favorite`, `sortOrder`. Транспорт `type: VlessTransport` (`tcp|ws|http|grpc|httpupgrade|quic|xhttp|kcp`), `security: VlessSecurity` (`tls|reality|none`), `encryption` (строка `none` или `mlkem768x25519plus…`), `sni`, `alpn`, `fingerprint`, `flow`, ключи Reality, поля ws/http/grpc/xhttp, `xhttpExtra` (включая `xmux` и `download`), `tlsExtras`, `transportExtras`, `multiplex`, `packetEncoding`, `tcpFastOpen`, `connectTimeout`. VMess: `vmessSecurity`, `alterId`. Trojan и Shadowsocks: `password`; у Shadowsocks ещё `ssMethod`, `plugin`, `pluginOptions`. Неизвестные параметры — `extraQuery` и `retained`. Схема хранилища не поднималась: новые поля имеют значения по умолчанию.
Секретные поля: `uuid`, пароль, `realityPublicKey`, `realityShortId`, строка `encryption`, `ech`, `sourceLink`.

`VlessUuid.isValid` — единая проверка UUID (версии 1–8). `hasCompleteRealityKeys()` требует public key 32 байта в base64; short id может быть пустым. `ProfilePolicy.requireValid` — общая проверка для сохранения и компилятора.

### Enum со строковым представлением (`WireEnums.kt`)
`VlessTransport`, `VlessSecurity`, `VlessEncryption`, `ProxyProtocol`, `RetainedReason`, `XhttpMode`, `TunStack`, `SingBoxLogLevel` реализуют `WireValue`. `LenientWireSerializer` пишет `wire` и читает мягко: неизвестное значение → fallback (`TCP`, `TLS`, `NONE`, `VLESS`, `UNKNOWN`, `AUTO`, `MIXED`, `INFO`). Покрыто `StorageCompatibilityTest`. `type: kcp` — транспорт; неизвестная строка по-прежнему читается как TCP.

`id` импорта — первые 16 hex SHA-256 от прежнего ключа `uuid|host|port|type|security|sni|flow|wsPath|wsHost|grpcServiceName` и, для xhttp, `path|host|mode|canonical extra`. Непустые новые отличия (протокол, packet encoding, mlkem, insecure, tfo, ech, mux, сервер download) дописываются в конец ключа. Минимальная ссылка TLS/TCP даёт прежний id. `sourceLink`, `extraQuery` и `retained` в id не входят.

### `TunnelPolicy`
Единая политика туннеля, сериализуется в JSON, хранится в репозитории и передаётся в сервис через `Intent`-extra.

| Поле | По умолчанию | Смысл |
|---|---|---|
| `routingMode` | `FULL_TUN` | `FULL_TUN` — все приложения; `PER_APP_ALLOWED` — только `includedPackageNames`; `PER_APP_EXCLUDED` — все, кроме `excludedPackageNames` |
| `includedPackageNames` (в JSON — `allowedPackageNames`) | `[]` | приложения режима «только выбранные»; хранятся независимо от режима |
| `excludedPackageNames` | `[]` | приложения режима «все, кроме выбранных» |

`activePackageNames` — список текущего режима; `splitLegacyPackageList()` — перенос из схемы с одним общим списком.
| `tunIpv4Cidr` | `198.18.0.1/30` | адрес TUN |
| `mtu` | `1500` | 1280..9000 |
| `dnsMode` | `SYSTEM` | `SYSTEM` (локальный резолвер Android) или `DOH` |
| `dohServer` / `dohPath` / `dohSni` | `1.1.1.1` / `/dns-query` / `cloudflare-dns.com` | параметры DoH |
| `localDnsDomains` | `[]` | суффиксы доменов, резолвимые системным DNS даже в режиме DoH (≤128) |
| `bypassDomains` | `[]` | суффиксы, соединения к которым и к поддоменам идут в `direct` (≤128). Пустой список допустим. Не заменяет `localDnsDomains` |
| `systemDnsPackageNames` | `[]` | приложения, чьи DNS-запросы идут в системный DNS (≤4096) |
| `singleConnectAttempt` (в JSON — `failClosed`) | `true` | `true` → одна попытка подключения, без повторов; **не** системный Kill Switch |
| `singBoxLogLevel: SingBoxLogLevel` | `INFO` | `trace/debug/info/warn/error` |
| `tunStack: TunStack` | `MIXED` | `mixed/system/gvisor` |

`normalizeBypassDomain` / `normalizeBypassDomains` — общая нормализация (trim, один префикс `*.`, ведущие точки, без смены регистра; пустые отбрасываются, порядок первого вхождения сохраняется). `bypassDomainsFromInput` — то же плюс отказ: длина элемента >253, шаблон `^[a-zA-Z0-9.-]+$`, IP, список >128. `validate()` проверяет уже хранимый список той же нормализацией каждого элемента: пустая строка в хранилище — ошибка, а не тихое отбрасывание.

`TunnelPolicy.validate(): Result<Unit>` — единственная точка валидации; ошибки — `VpnError` (`invalid_mtu`, `invalid_tun_ipv4_cidr`, `per_app_requires_packages`, `invalid_doh_server`, `invalid_doh_path`, `invalid_doh_sni_for_ip`, `invalid_package_name`, `too_many_packages`, `too_many_local_dns_domains`, `invalid_local_dns_domain`, `invalid_bypass_domain`, `too_many_bypass_domains`). Уровень журнала и стек TUN проверяет тип. Для IP-адреса DoH-сервера SNI обязателен.

### `VpnSessionState`
`Disconnected | Connecting | Recovering(attempt, maxAttempts) | Connected | Disconnecting | Error(error: VpnError)`.
`Error` выставляется кратковременно и сразу сменяется `Disconnected` (ошибка живёт в `VpnSessionController.lastError`).

### `DnsHostValidation.kt`
`isValidIpv4`, `isValidIpv4Cidr`, `isIpHost` (IPv4/IPv6; IPv6 — упрощённая проверка регулярным выражением). `internal`/`private` — используются `TunnelPolicy` и компилятором.

## application

### `VpnSessionController`
Сессия VPN: подключение, отключение, выравнивание по `TunnelStatus`. Зависимости — порты; `dispatcher` (по умолчанию `Default`) и `scope` внедряются, `eventLog` пишет неудачные попытки с цепочкой причин. Публичный API:

| Метод | Что делает |
|---|---|
| `state: StateFlow<VpnSessionState>`, `lastError: StateFlow<VpnError?>` | наблюдаемое состояние; ошибка — типизированная, см. [glossary.md](glossary.md) |
| `connect()` | запуск `connectSuspend` в собственном scope, игнорируется, если уже идёт |
| `connectSuspend(): Result<Unit>` | см. алгоритм ниже |
| `disconnectSuspend()` | отменяет `connectJob`, ставит `Disconnecting`, `systemVpn.stopVpnAndAwait()`, затем `Disconnected` |
| `isBusy` | подключено / подключается / отключается |
| `singBoxCoreVersion()` | версия ядра |
| `tunnelStatus: StateFlow<TunnelStatus>` | фактическое состояние туннеля из `SystemVpnPort`; контроллер подписан на него с момента создания |

**Алгоритм `connectSuspend`** (под `Mutex`; если `Connected` и туннель `Running` — сразу успех):
1. Прочитать политику; `maxAttempts = if (singleConnectAttempt) 1 else 3`.
2. Для каждой попытки: состояние `Connecting` (для 2+ — `Recovering`), очистить `lastError`; затем
   активный профиль → проверка секретов (`uuid` непустой; для Reality — public key) → `policy.validate()` → `compile` → `configWriter.writeSessionConfig` → `systemVpn.startVpn(policy, path)` → `systemVpn.smokeCheck(policy)` → проверка `tunnelStatus is Running` → `Connected` (и повторная проверка после записи).
3. Неудача → `systemVpn.stopVpn()` (best-effort) и экспоненциальная пауза `1s << (attempt-1)`.
4. После всех попыток: `lastError`, состояние `Error` → `Disconnected`, `Result.failure`.

**Подписка на `tunnelStatus`**: `Stopped` при `Connected` → `Disconnected` и `lastError = error` (если остановка с причиной, напр. `vpn_revoked`; отключение пользователем ошибки не даёт); `Running` при `Disconnected/Error` → `Connected`. В `Connecting/Recovering/Disconnecting` события игнорируются (сервис кратко публикует `Stopped` при пересоздании ядра).

### `ProfileService`
Операции с профилями; общий `lastError` сессии не трогает, ошибки — в `Result`.

| Метод | Что делает |
|---|---|
| `parseLink(link)` | `ShareLinkParser`: `vless`, `vmess`, `trojan`, `ss`. Hysteria2/TUIC/WireGuard и соседние схемы — `link_scheme_deferred`, профиль не создаётся |
| `importLink(link, activate)` | разбор + `ProfilePolicy` + сохранение; QR-импорт делает профиль активным |
| `update(id, draft)` | нормализация (trim, сброс полей чужого транспорта и Reality, `flow` только у TCP) + `ProfilePolicy.requireValid` + upsert; `id` неизменяем |
| `delete(id)` | запрещено для активного профиля, пока `isTunnelBusy()` (`profile_delete_requires_disconnect`); сбрасывает `activeProfileId` |

### `VpnPorts.kt`
См. таблицу портов в [architecture.md](architecture.md).

## infrastructure

### `SingBoxConfigCompiler`
Генерирует JSON для ядра — подробно в [sing-box-config.md](sing-box-config.md). JSON без `prettyPrint` (меньше структуры при дампе).

### `VlessLinkParser` / `VlessLinkFormatter`
- `ShareLinkParser` разбирает `vless://`, `vmess://` (base64 JSON), `trojan://` и `ss://`. Транспорты: `tcp`, `ws`, `http`/`h2`, `grpc`, `httpupgrade`, `quic`, `xhttp`/`splithttp`, `kcp`/`mkcp`. Пустая строка и пустой JSON не создают поле. Непустой query перекрывает то же поле в `extra`; разные непустые значения пишут имя поля в `conflicts` и не роняют импорт. Неизвестный ключ остаётся в `retained`. `extra` — JSON, иначе одна попытка base64. Reality требует `pbk`; `fp` и `sid` не обязательны. gRPC `mode` остаётся в `extraQuery`. Имя обрезается до 64 символов.
- `VlessLinkFormatter.export` возвращает `sourceLink`, если он есть. `format` собирает ссылку из модели и не подставляет `fp`, если отпечаток пуст.
- Чужие схемы — `link_not_vless`. Отложенные схемы ядра без общего транспорта — `link_scheme_deferred`.

### `LogRedaction`
`redactForLog` маскирует UUID, userinfo `vless`/`trojan`/`ss`, payload `vmess://` и `ss://`, `pbk=`, `sid=`, `encryption=`, `ech=` и session-пути. Unix-регулярка по-прежнему оставляет обычные пути, кроме session-файлов.

## Тесты shared

| Файл | Покрывает |
|---|---|
| `VpnSessionControllerRecoveryTest` | ретраи, fail-closed, single-flight, ожидание остановки, удаление профиля, обновление профиля, игнор промежуточного «stopped» |
| `SingBoxConfigCompilerTest` | структура JSON (tun, DNS, outbounds, route) |
| `TunnelPolicyValidationTest` | границы MTU, DoH, лимиты списков |
| `VlessLinkParserTest`, `VlessLinkFormatterTest` | разбор и круговой формат |
| `LogRedactionTest` | маскирование |
