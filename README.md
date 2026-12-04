# Projetor Mouse 🖱️📽️

Controle o projetor **HY320** (ou qualquer Android) pelo navegador do celular: mover o cursor, clicar, rolar, voltar, digitar, abrir apps e abrir o espelhamento de tela. **Não precisa do controle físico.**

## ⬇️ Baixar o APK
**https://github.com/isaqueseucorretor/projetor-mouse/releases/latest/download/ProjetorMouse.apk**

O GitHub gera o APK automaticamente a cada atualização (aba **Actions**).

## Instalar no projetor (uma vez só, com o controle físico)
1. Baixe o APK pelo navegador do projetor (link acima) **ou** copie para um pendrive e abra pelo gerenciador de arquivos.
2. Se perguntar, permita **instalar apps de fontes desconhecidas**.
3. Abra o app **Projetor Mouse** → botão **Ativar o controle** → em *Acessibilidade*, ative **Projetor Mouse** → Permitir.
4. Pronto. Aparece um **QR Code** no canto da tela. Leia com a câmera do celular.

A partir daí, **toda vez que o projetor ligar** o QR aparece sozinho e some quando o celular conecta.

## Como usar no celular
| Gesto | Ação |
|---|---|
| Deslizar 1 dedo | Move o cursor |
| Tocar | Clique |
| Segurar | Clique longo |
| Deslizar 2 dedos | Rolar |
| Tocar com 2 dedos | Voltar |

Botões: Voltar, Início, Abertos, Volume, Digitar, Apps, **QR na tela** e **📲 Espelhar a tela do celular**.

**Espelhar:** abre o receptor de espelhamento do próprio projetor e mostra o passo a passo no celular (Android: *Transmitir / Smart View*; iPhone: *Espelhar Tela*). Celular e projetor no mesmo Wi-Fi.

## Se a opção de Acessibilidade não aparecer no projetor
Ative pelo computador com ADB (mesma rede):
```
adb connect IP_DO_PROJETOR:5555
adb shell settings put secure enabled_accessibility_services com.isaque.projetormouse/com.isaque.projetormouse.MouseService
adb shell settings put secure accessibility_enabled 1
```
