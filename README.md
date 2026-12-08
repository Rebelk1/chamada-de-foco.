# Chamada de Foco (Android)

App que liga para você no horário marcado, mesmo com o celular bloqueado, e toca um recado gravado por você ao atender.

## Como gerar o APK
Cada envio para a branch `main` roda o GitHub Actions ("Gerar APK"), que compila o app e publica o arquivo `ChamadaDeFoco.apk` na aba **Releases** do repositório.

## Como instalar
1. No celular, abra a página de Releases deste repositório e baixe `ChamadaDeFoco.apk`.
2. Abra o arquivo. Se o Android pedir, permita "instalar apps desconhecidos" para o navegador ou para o app de arquivos.
3. Abra o Chamada de Foco e libere as permissões que ele mostrar no topo.

## Estrutura
- `app/src/main/assets/index.html`: tela principal (horários, áudios, histórico).
- `app/src/main/assets/call.html`: tela de chamada.
- `RingService.kt`: toque, vibração e recado.
- `Scheduler.kt` / `AlarmReceiver.kt`: alarmes exatos e reagendamento após reiniciar.
