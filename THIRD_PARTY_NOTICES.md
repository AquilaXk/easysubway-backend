# Third-Party Software Notices and Information

This project incorporates components, architectural patterns, and low-level algorithms from the following open-source projects under permissible licenses:

---

## 1. fastutil

- **Project**: [vigna/fastutil](https://github.com/vigna/fastutil)
- **Copyright**: Copyright (C) 2002-2024 Sebastiano Vigna
- **License**: Apache License, Version 2.0
- **Notice**:
  - Hash mixing function `HashCommon.mix(long)` using the 64-bit golden-ratio multiplier (`0x9E3779B97F4A7C15L`) and shift-xor operations.
  - Open-addressing table indexing, flat array slot mapping, and dirty touched slot tracking patterns.
  - Applied in `com.easysubway.route.application.service.PrimitiveLongObjectMap` and `com.easysubway.route.application.service.BitPackedOdFareStore`.

```
                                 Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/
```

---

## 2. nigiri

- **Project**: [motis-project/nigiri](https://github.com/motis-project/nigiri)
- **Copyright**: Copyright (c) 2022 Felix Gündling / MOTIS Project
- **License**: MIT License
- **Notice**:
  - Timetable flat contiguous memory layout and static integer indexing for transit entities.
  - 64-bit service day bitfield masking and active day presence testing without locks.
  - 64-bit word packing matrix design for origin-destination transit metrics.
  - Applied in `com.easysubway.route.application.service.RouteTimetableRaptorPlanner` and `com.easysubway.route.application.service.BitPackedOdFareStore`.

```
MIT License

Copyright (c) 2022 Felix Gündling / MOTIS Project

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## 3. Guava (Google Core Libraries for Java)

- **Project**: [google/guava](https://github.com/google/guava)
- **Copyright**: Copyright (C) 2011 The Guava Authors
- **License**: Apache License, Version 2.0
- **Notice**:
  - In-memory bounded cache structure (`CacheBuilder`) and concurrent map view with strict capacity bounds.
  - Applied in `com.easysubway.realtime.application.RealtimeGatewayService`.

```
                                 Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/
```

## 4. Tabler UI (`tabler/tabler`) & Tabler Icons (`tabler/tabler-icons`)
- **Upstream**: https://github.com/tabler/tabler , https://github.com/tabler/tabler-icons (`v3.53.0`)
- **License**: MIT License
- **Attribution**: Copyright (c) 2018-2026 The Tabler Authors (Paweł Kuna)
- **Vendored / Ported Assets & Files**:
  - `backend/src/main/resources/static/vendor/tabler-icons-3.53.0/LICENSE`
  - `backend/src/main/resources/static/vendor/tabler-icons-3.53.0/SHA256SUMS.txt`
  - `backend/src/main/resources/static/vendor/tabler-icons-3.53.0/icons/*.svg` (32 verbatim outline SVG icons)
  - `backend/src/main/resources/static/icons/admin-symbols.svg` and `tabler-symbols.svg` (sprites composed verbatim from vendored `@tabler/icons@3.53.0` SVGs)
  - `backend/src/main/resources/static/css/admin-components.css`
  - `backend/src/main/resources/static/css/admin-data.css`
  - `backend/src/main/resources/static/css/operator-v3.css`
- **3-Step OSS Evaluation**:
  1. Standalone package check: Spring Boot/Thymeleaf static assets do not use an npm/Sass build pipeline (`vendor/` is SRI/SHA-256 verified), and importing Tabler's full CSS bundle introduces raw hex colors, shadows, and radii disallowed by `AdminDesignGuardTest`. Verbatim outline `.svg` files + `LICENSE` + `SHA256SUMS.txt` ARE vendored directly into `static/vendor/tabler-icons-3.53.0/`.
  2. Existing dependency reuse: no icon SVG library or table/datagrid/card CSS primitives exist in `vendor/` (`htmx`, `alpinejs-csp`, `chartjs`).
  3. Reference port & optimization: vendored verbatim `@tabler/icons@3.53.0` outline SVGs and composed `<symbol>` sprites (`admin-symbols.svg`, `tabler-symbols.svg`), plus adapted Tabler `_cards.scss` (`.card-table`), `_tables.scss` (`tabular-nums`), `_datagrid.scss` (`.datagrid`), and `_empty.scss` mapped strictly to `--admin-*` semantic tokens.

## 5. Primer CSS (`primer/css`)
- **Upstream**: https://github.com/primer/css
- **License**: MIT License
- **Attribution**: Copyright (c) GitHub, Inc.
- **Ported / Adapted Files**:
  - `backend/src/main/resources/static/css/admin-components.css`
  - `backend/src/main/resources/static/css/operator-v3.css`
  - `backend/src/main/resources/templates/admin/fragments/empty-state.html`
  - `backend/src/main/resources/templates/operator/fragments/empty-state.html`
- **3-Step OSS Evaluation**:
  1. Standalone package check: Primer's compiled CSS depends on Sass build steps and palette variables outside the `--admin-*` design token contract enforced by `AdminDesignGuardTest`.
  2. Existing dependency reuse: no blankslate, subhead, or counter primitives exist in `vendor/`.
  3. Reference port & optimization: adapted Primer `.blankslate` (icon badge, title, concise next-action hierarchy), `.Subhead` header divider pattern, and `.Counter` numeric pill mapped to `--admin-*` semantic tokens without runtime overhead or raw color literals.
