# 7xMail Glass

Cliente Android nativo (WebView) para el servicio 7xMail. Abre `https://7xmail.minehunt.xyz` y aplica una apariencia glassmorphism. El backend, las cuentas y las sesiones siguen siendo gestionados por el sitio web.

## Compilación automática

Cada push a `main` y cada ejecución manual compila un APK debug con GitHub Actions. El APK se publica como artefacto descargable en la ejecución del workflow.

## Requisitos y notas

- Android 6.0 (API 23) o superior.
- Conexión a internet y acceso al dominio 7xMail.
- Esta app es un cliente online; no contiene un servidor de correo local.
