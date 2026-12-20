---
name: "Tu Vacuna PAI"
description: "Sistema de diseño SaaS empresarial para la gestión clínica, logística y territorial del Programa Ampliado de Inmunizaciones (PAI) en Colombia."
---

## Overview

**Tu Vacuna PAI** adopta una estética **Corporativa / Clínica Moderna** orientada a la eficiencia operativa, la precisión de los datos y la claridad visual en entornos sanitarios de alta exigencia. La interfaz prioriza la legibilidad inmediata sobre superficies claras y neutras, evitando elementos decorativos, degradados excesivos o tarjetas innecesarias.

El sistema está diseñado para dos perfiles complementarios: administradores y coordinadores en la plataforma web de escritorio, y vacunadores en campo mediante la aplicación móvil operativa con soporte offline.

## Colors

La paleta combina un azul clínico profundo como color primario (`primary`) —alineado con la identidad institucional del ícono de vacunación— y un verde petróleo (`secondary`) para acciones de apoyo, estados de sincronización y seguimiento logístico. Los neutros fríos garantizan una jerarquía limpia sobre fondos claros (`surface`), reservando los colores semánticos (`success`, `warning`, `error`) exclusivamente para estados operativos, alertas de cadena de frío, vencimientos de lotes y validaciones clínicas.

- **Primary & Primary Container:** Azul clínico de alta legibilidad para acciones principales, navegación activa y énfasis institucional.
- **Secondary:** Verde petróleo para indicadores de cobertura, estado de conectividad y flujos de custodia.
- **Neutral & Surfaces:** Escala de grises azulados claros para separar el lienzo de trabajo (`surface-container-low`) de los contenedores de datos (`surface-container-lowest`).
- **Semantic Status:** Verde (`success`), ámbar (`warning`) y rojo (`error`) con sus respectivos contenedores suaves para etiquetas de estado y alertas críticas.

```yaml
colors:
  primary: "#0037B0"
  on-primary: "#FFFFFF"
  primary-container: "#1D4ED8"
  on-primary-container: "#FFFFFF"
  secondary: "#006A63"
  on-secondary: "#FFFFFF"
  secondary-container: "#99EFE5"
  on-secondary-container: "#003733"
  error: "#BF0715"
  on-error: "#FFFFFF"
  error-container: "#FFDAD6"
  on-error-container: "#690005"
  warning: "#904D00"
  on-warning: "#FFFFFF"
  warning-container: "#FFDCC3"
  on-warning-container: "#2F1500"
  success: "#006D30"
  on-success: "#FFFFFF"
  success-container: "#C5FFCA"
  on-success-container: "#00210A"
  background: "#F8F9FF"
  on-background: "#0B1C30"
  surface: "#F8F9FF"
  surface-dim: "#E5EEFF"
  surface-bright: "#FFFFFF"
  surface-container-lowest: "#FFFFFF"
  surface-container-low: "#EFF4FF"
  surface-container: "#E5EEFF"
  surface-container-high: "#DCE9FF"
  surface-container-highest: "#D3E4FE"
  on-surface: "#0B1C30"
  surface-variant: "#E0E1F4"
  on-surface-variant: "#434655"
  outline: "#747686"
  outline-variant: "#C4C5D7"
  inverse-surface: "#213145"
  inverse-on-surface: "#EAF1FF"
  inverse-primary: "#B7C4FF"
```

## Typography

Se utiliza una estrategia tipográfica técnica y altamente legible: **Mulish** para títulos e indicadores clave (KPIs), **Instrument Sans** para etiquetas, tablas y formularios de alta densidad, y **Spline Sans Mono** para códigos de lote, documentos de identidad, fechas de vencimiento y cifras tabulares.

```yaml
typography:
  display-lg:
    fontFamily: "Mulish"
    fontSize: 36px
    fontWeight: 700
    lineHeight: 42px
    letterSpacing: -0.5px
  display-lg-mobile:
    fontFamily: "Mulish"
    fontSize: 28px
    fontWeight: 700
    lineHeight: 34px
    letterSpacing: -0.25px
  headline-lg:
    fontFamily: "Mulish"
    fontSize: 24px
    fontWeight: 700
    lineHeight: 30px
    letterSpacing: -0.25px
  headline-md:
    fontFamily: "Mulish"
    fontSize: 20px
    fontWeight: 700
    lineHeight: 26px
    letterSpacing: -0.15px
  title-lg:
    fontFamily: "Mulish"
    fontSize: 18px
    fontWeight: 600
    lineHeight: 24px
    letterSpacing: 0px
  title-md:
    fontFamily: "Instrument Sans"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 22px
    letterSpacing: 0px
  body-lg:
    fontFamily: "Instrument Sans"
    fontSize: 15px
    fontWeight: 400
    lineHeight: 22px
    letterSpacing: 0px
  body-md:
    fontFamily: "Instrument Sans"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
    letterSpacing: 0px
  body-sm:
    fontFamily: "Instrument Sans"
    fontSize: 13px
    fontWeight: 400
    lineHeight: 18px
    letterSpacing: 0px
  label-lg:
    fontFamily: "Instrument Sans"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 20px
    letterSpacing: 0.1px
  label-md:
    fontFamily: "Instrument Sans"
    fontSize: 12px
    fontWeight: 600
    lineHeight: 16px
    letterSpacing: 0.2px
  label-sm:
    fontFamily: "Instrument Sans"
    fontSize: 11px
    fontWeight: 600
    lineHeight: 14px
    letterSpacing: 0.3px
  mono-md:
    fontFamily: "Spline Sans Mono"
    fontSize: 13px
    fontWeight: 500
    lineHeight: 18px
    letterSpacing: 0px
  mono-sm:
    fontFamily: "Spline Sans Mono"
    fontSize: 12px
    fontWeight: 400
    lineHeight: 16px
    letterSpacing: 0px
```

## Layout & Spacing

La plataforma web utiliza una arquitectura de **barra lateral fija por categorías** (256px en escritorio, colapsable en tablet/móvil) y un área de trabajo fluida con una grilla de 12 columnas y márgenes de `24px`. La aplicación móvil emplea una grilla fluida de una columna con objetivos táctiles mínimos de `44px` para trabajo de campo. Se aplica una escala estricta basada en múltiplos de `4px` y `8px`.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 16px
  gutter-lg: 24px
  gutter-xl: 32px
  section: 40px
  page-margin: 24px
```

## Elevation & Depth

Se emplea una estrategia de **capas tonales y bordes sutiles de 1px** (`outline-variant`) en lugar de sombras pesadas o desenfoques de vidrio (`backdrop-blur` prohibido). El fondo general de la aplicación (`surface-container-low`) contrasta suavemente con las tarjetas de contenido, tablas y paneles (`surface-container-lowest`). Las elevaciones flotantes (menús desplegables y modales) combinan un borde de `1px` con una sombra ambiental mínima y difusa.

## Shapes

Las esquinas son moderadamente redondeadas para transmitir precisión técnica sin perder cercanía clínica: `8px` (`DEFAULT`) para botones, campos de entrada y tarjetas estándar; `12px` (`md`) para paneles principales y contenedores de tablas; y `9999px` (`full`) únicamente para insignias de estado (*badges*) y avatares.

```yaml
rounded:
  sm: 4px
  DEFAULT: 8px
  md: 12px
  lg: 16px
  full: 9999px
```

## Motion & Micro-interaction

Las transiciones son rápidas, discretas y funcionales. Los cambios de estado en botones, filas de tabla e interruptores ocurren en `100ms` para dar respuesta inmediata, mientras que la apertura de paneles o modales toma `200ms` con desaceleración suave. Se respeta `prefers-reduced-motion` y no se utilizan animaciones decorativas ni bucles continuos (salvo indicadores reales de sincronización activa).

```yaml
motion:
  state-change:
    duration: 100ms
    delay: 0ms
    timingFunction: ease-out
  surface-enter:
    duration: 200ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-exit:
    duration: 150ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

- **Tono:** Directo, clínico, preciso y respetuoso. Sin tecnicismos innecesarios ni lenguaje promocional.
- **Capitalización:** Tipo oración (*Sentence case*) en encabezados, botones, etiquetas de menú y columnas de tabla.
- **Terminología PAI Colombia:** Usar términos estándar del sector salud colombiano: *IPS*, *ESE*, *Vacunador*, *Atención*, *Biológico*, *Lote*, *Frasco monodosis/multidosis*, *Jornada intramural / extramural*, *Custodia*, *Cadena de frío*.
- **Etiquetas de acción:** Verbos claros orientados al resultado (*Registrar atención*, *Exportar reporte*, *Asignar lote*, *Sincronizar ahora*).
- **Números y fechas:** Formato numérico colombiano con punto para miles (`12.450 dosis`), fechas en formato `DD/MM/AAAA` y cifras en `tabular-nums`.

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Badge** → `@components/badge.html` — `badge-numeric`, `badge-dot`
- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Table** → `@components/table.html` — `table-standard`, `table-interactive`, `table-selectable`
- **Typography** → `@components/typography.html` — `typography-display`, `typography-body`, `typography-label`
