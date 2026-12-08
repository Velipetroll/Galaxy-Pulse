<p align="left">
  <img src="screenshots/galaxy-pulse-icon.svg" alt="Galaxy Pulse Icon" width="84" />
</p>

# Galaxy Pulse

Monitor nativo de ritmo cardíaco en Android diseñado con interfaz **AMOLED Pulse** (`#000000`) para teléfonos con sensor óptico integrado (como Samsung Galaxy S7, S7 Edge, S8, S9, S10 y dispositivos compatibles), sin necesidad de Samsung Health ni cuentas en la nube.

## Capturas de pantalla (Samsung Galaxy S7 Edge)

<table>
  <tr>
    <td align="center" width="25%"><strong>Pantalla Principal</strong></td>
    <td align="center" width="25%"><strong>Evaluación &amp; HRV</strong></td>
    <td align="center" width="25%"><strong>Historial &amp; Tendencia</strong></td>
    <td align="center" width="25%"><strong>Widget AMOLED</strong></td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="screenshots/home-amoled.png" alt="Pantalla principal de Galaxy Pulse" width="220" /></td>
    <td align="center" width="25%"><img src="screenshots/evaluation-amoled.png" alt="Evaluación clínica y HRV de Galaxy Pulse" width="220" /></td>
    <td align="center" width="25%"><img src="screenshots/history-amoled.png" alt="Pantalla de historial de Galaxy Pulse" width="220" /></td>
    <td align="center" width="25%"><img src="screenshots/widget-amoled.png" alt="Widget AMOLED de Galaxy Pulse" width="220" /></td>
  </tr>
</table>

## Características principales

- **UI 100% nativa AMOLED Pulse:** fondo negro puro `#000000`, halo concéntrico en `Canvas` (`PulseHaloView`) y onda de latidos en vivo sincronizada con cada detección real del sensor (`PulseWaveView`).
- **Calibración de 10 segundos y filtrado estadístico:** descarta picos atípicos, oculta los números durante la calibración y calcula un promedio recortado (trimmed mean) junto con **Mín / Máx** y **Zona cardíaca**.
- **Evaluación post-medición y HRV (RMSSD):** hoja inferior AMOLED que clasifica tu frecuencia en reposo, analiza estabilidad del ritmo, estima HRV/estrés a partir de los intervalos reales entre latidos y compara contra tu historial personal.
- **Historial con gráfica nativa y exportación:** gráfica de tendencia en `Canvas` con banda normal (`60–100 bpm`), deslizar para borrar con *Deshacer*, y exportación a `.csv` o resumen de texto.
- **Widget AMOLED en segundo plano:** escanea directamente desde el escritorio mediante *Foreground Service* sin abrir la app y actualiza el resultado en el propio widget.
- **Recordatorio diario offline:** notificación local programable desde *Ajustes* (reprogramable tras reinicios).
- **Optimización Release (R8):** build final minificada y con recorte de recursos (`~2.3 MB`).

## Pruebas y dispositivo verificado

- **Dispositivo de prueba:** Samsung Galaxy S7 Edge (`1440×2560` / `360×640dp`, pantalla Super AMOLED, sensor óptico integrado **MAXIM MAX86902**).
- **Pruebas unitarias:** `./gradlew testDebugUnitTest` (`HeartRateAnalyzerTest`: calibración de 10 s, auto-detención, rechazo de picos atípicos y cálculo de HRV/RMSSD).
- **Build Release:** `./gradlew assembleRelease` con optimización R8 (`minifyEnabled true` + `shrinkResources true`, APK final de `~2.3 MB`).

## Compilación

```bash
./gradlew testDebugUnitTest assembleRelease
```

## Licencia

Distribuido bajo licencia **GPL-3.0** (basado originalmente en [Eco-Gaming/HeartRateMonitor](https://github.com/Eco-Gaming/HeartRateMonitor)).
