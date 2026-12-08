# Генерация конфигурации sing-box

Класс: `shared/.../infrastructure/SingBoxConfigCompiler.kt`. Вход — `VlessProfile` + `TunnelPolicy`, выход — компактная JSON-строка (`Json { prettyPrint = false }`). Ядро в `libbox.aar` — **`v1.14.3-extended-2.7.3`** (`shtorm-7/sing-box-extended`, только `arm64-v8a`). Официальный sing-box 1.14.3 транспорта `xhttp` не содержит, поэтому AAR собран из этого дерева. Проверить: строка `1.14.3-extended-2.7.3` в `jni/arm64-v8a/libbox.so`. Перед сменой дерева сверять `experimental/libbox`: `CommandServer` должен совпасть, а новый метод `PlatformInterface` нужно реализовать в `NothingVpnService`. Лицензия ядра — `third_party/sing-box/LICENSE`; формат DNS-серверов (`type`/`server`/`action`) — новый (1.12+).

## Структура результата

```jsonc
{
  "log":      { "level": "<policy.singBoxLogLevel.wire>" },
  "dns":      { ... },                 // см. ниже
  "inbounds": [ { "type": "tun", "tag": "tun-in", ... } ],
  "outbounds": [ vless "proxy-node", selector "proxy", direct "direct" ],
  "route":    { "final": "proxy", "auto_detect_interface": true,
                "rules": [ { "port": [53], "action": "hijack-dns" } ] }
                // если bypassDomains непуст — перед hijack правило sniff, после него domain_suffix → direct
}
```

### inbound `tun-in`
`address: [tunIpv4Cidr]`, `mtu`, `auto_route: true`, `strict_route: true`, `stack: tunStack`. На Android `auto_route` приводит к тому, что libbox передаёт маршруты, DNS и фильтры приложений в `TunOptions`, а `NothingVpnService.openTun` применяет их к `VpnService.Builder`. Фильтрация по приложениям задаётся не в JSON, а через `OverrideOptions.includePackage/excludePackage` при `startOrReloadService`.

### outbounds
- `proxy-node` — `vless`, `vmess`, `trojan` или `shadowsocks` по `protocol`. У VLESS опционально `flow` (только TCP и только если mux выключен) и `encryption`, если это не `none`. Shadowsocks не получает `tls` и `transport`.
- `proxy` — `selector` с единственным `proxy-node` (нужен, чтобы `urlTest("proxy")` из `LibboxProxyProbe` тестировал настоящий исходящий канал).
- `direct`. Устаревший special outbound `block` (удалён в 1.13) не генерируется — блокировка при необходимости делается правилом с `"action": "reject"`; проверяет `compile_hasNoLegacySpecialOutbounds`.

**TLS** (`security != none`): `enabled`, `server_name = sni ?: host`, `alpn`, поля `tlsExtras`. `utls.enabled` пишется для Reality всегда, даже без `fp`; имя отпечатка пишется только если оно задано (ядро само берёт chrome). `reality.public_key` обязателен, `short_id` — только если не пуст. ECH вместе с Reality и spoof вместе с Reality отвергаются до записи JSON. Строка `ech` из ссылки хранится в профиле и возвращается в ссылку, в JSON ядра не пишется: с блоком `ech` это ядро на uTLS сбрасывает соединение, без него тот же профиль подключается (`common/tls/utls_client.go`).

**Transport**: `tcp` → нет блока; `ws` и `httpupgrade` → path и Host; `http` → host/path/method; `grpc` → `service_name`; `quic` → `{type: quic}`; `kcp` → `{type: mkcp}` только с заданными полями; `xhttp` → блок ниже. `multiplex` пишется, если блок включён или в нём есть поля.

**XHTTP** (`type=xhttp`, в ссылке синоним `splithttp`). Это не второй движок: тот же outbound `vless`, другой `transport`. `flow` в конфиг не пишется (Vision только для TCP). Поля:

| Ссылка / профиль | JSON sing-box |
|---|---|
| `path` (`xhttpPath`, иначе `/`) | `transport.path` |
| `host` (`xhttpHost`) | `transport.host` |
| `mode` (`auto` / `packet-up` / `stream-up` / `stream-one`) | `transport.mode` |
| `extra` (типизированный `XhttpExtra`, не сырой JSON) | snake_case того же блока: `x_padding_bytes`, `headers`, `xmux.max_concurrency` и остальные клиентские поля |

`x_padding_bytes` пишется всегда: из профиля или `100-1000`. Явный ноль отвергается до ядра. Пустой `xmux` в JSON не пишется. `download` пишется, если в нём заполнено хотя бы одно поле: пустой объект не сохраняется и проверку не роняет. Заполненный запрещён в `stream-one`; у него тоже есть `x_padding_bytes` (из вложенного потока или `100-1000`), иначе ядро считает padding выключенным. Неизвестные и серверные ключи `extra` остаются в `retained` и в JSON ядра не попадают.

Схема совпадает с `option/v2ray_transport.go` тега `v1.14.3-extended-2.7.3`: `type = xhttp`, `mode`, `path`, `host`, обязательный `x_padding_bytes`, остальные поля extra — по наличию. `xmux` не пишется, пока пользователь его не задал: любое заданное поле отключает остальные значения по умолчанию ядра. `bindInterfaceControl` в этом дереве вызывается только для опции `bind_interface`, которой наши профили не задают; реализация всё равно защищает сокет через `VpnService.protect`, как `autoDetectInterfaceControl`.

### dns
| `dnsMode` | Результат |
|---|---|
| `SYSTEM` | `final: local`, `reverse_mapping: true`, один сервер `{type: local, tag: local, prefer_go: false}`. Отдельного dns-правила для `bypassDomains` нет |
| `DOH` | `final: doh`, сервер `local` + `{type: https, tag: doh, server, server_port: 443, path, tls{server_name: sni}}`; если `dohServer` — не IP, добавляется `domain_resolver: local`; правила `rules[]` с `action: route → local` для `domain_suffix` и `package_name` из `systemDnsPackageNames`. В `domain_suffix` сначала `localDnsDomains`, затем суффиксы `bypassDomains` без повторов. Если локальных доменов не было, а обход есть — правило всё равно создаётся |

Для приложений с собственным DoH системные DNS-правила не действуют (ограничение, описанное в README).

### route
`final: proxy`, `auto_detect_interface: true`. Исходящий `direct` уже есть в `outbounds`, новый не создаётся. Нет geoip/geosite/rule-set. Per-app по-прежнему не в JSON, а в `OverrideOptions`.

Пустой `bypassDomains`: единственное правило — порт 53 → `hijack-dns`. Правил `sniff` и `domain_suffix` в `route.rules` нет (суффикс в `dns.rules` при DoH — это другое правило).

Непустой `bypassDomains` (суффиксы уже нормализованы: trim, один префикс `*.`, ведущие точки; регистр сохранён). Порядок `rules` строгий:
1. `{ "action": "sniff" }` — без `sniffer` и `timeout`. Ядро берёт снифферы по умолчанию, включая QUIC (`route/route.go`, `defaultPacketSniffers`).
2. порт 53 → `hijack-dns` — обязательно перед правилом домена.
3. `{ "domain_suffix": [...], "action": "route", "outbound": "direct" }` — сам домен и поддомены (`option/rule.go`, `DomainSuffix`). Действие `bypass` не используется: оно не уводит сниффнутый домен в `direct`.

При `dnsMode: SYSTEM` отдельного dns-правила для этих доменов нет; правило маршрута есть. `localDnsDomains` в `route.rules` не попадают.

## Соответствие policy ↔ платформа

| Поле policy | Где применяется |
|---|---|
| `tunIpv4Cidr`, `mtu`, `tunStack`, `singBoxLogLevel`, DNS, `bypassDomains` | JSON (`route`, а при DoH ещё `dns.rules`) |
| `routingMode`, `includedPackageNames` / `excludedPackageNames` | `OverrideOptions` (`includePackage` / `excludePackage`) |
| `singleConnectAttempt` | `VpnSessionController` (повторы), не ядро |
| DoH/локальные DNS | JSON + `LocalResolver` (локальный резолвер через `DnsResolver` Android) |

## Что учесть при изменениях
- Любое поле, которое добавляется в `TunnelPolicy`, нужно: сериализовать (значение по умолчанию!), валидировать в `validate()`, учесть в компиляторе/`OverrideOptions`, покрыть тестом в `SingBoxConfigCompilerTest`/`TunnelPolicyValidationTest`. Политика хранится как JSON и читается с `ignoreUnknownKeys`, поэтому старые сохранения должны оставаться совместимы.
- Сверено со списком устаревших возможностей sing-box (до 1.14): удалённых полей конфиг не использует. Впереди: опция TUN `stack` устарела в 1.15 и будет удалена в 1.17 — при обновлении ядра до 1.15+ убрать `tunStack` из конфига. Перед любым обновлением ядра сверяться с https://sing-box.sagernet.org/deprecated/ и смотреть WARN в журнале ядра при старте.
- Секреты попадают в JSON → файл существует только между `writeSessionConfig` и чтением сервисом (удаляется до запуска ядра).
- Отклонения от документации sing-box требуют обоснования (правило проекта). Документация: https://sing-box.sagernet.org/configuration/.
