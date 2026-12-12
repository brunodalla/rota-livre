# Segurança do Rota Livre

## O que impede alguém de colocar um app malicioso no seu celular

1. **Só o dono publica versões.** O repositório é público para leitura, mas só a conta `brunodalla` pode enviar código ou criar versões. Quem quiser sugerir mudanças abre um pedido (pull request), que só entra se o dono aprovar. Pedidos vindos de outras contas não têm permissão de publicar nada.
2. **Assinatura secreta.** Cada APK oficial é assinado com uma chave que fica só nos segredos do GitHub e numa cópia guardada pelo dono. Ela não está no código. O Android só instala uma atualização por cima do app se ela tiver a mesma assinatura.
3. **O app confere antes de instalar.** A atualização interna:
   - só baixa da página de versões deste repositório, por HTTPS;
   - confere o código SHA-256 do arquivo com o publicado na versão;
   - confere se é o mesmo app (mesmo nome de pacote);
   - confere se foi assinado pela mesma chave do app instalado.
   Se qualquer item falhar, o arquivo é apagado e nada é instalado.
4. **Você sempre confirma.** O Android mostra a tela de instalação toda vez. Nenhum app consegue se atualizar sozinho em silêncio.
5. **Montagem fechada.** O APK é montado pelo GitHub Actions com ações fixadas por hash, permissões mínimas, e a chave é apagada da máquina logo depois de usada. Só o job de publicação pode escrever no repositório, e só a partir da `main` deste repositório.

## O que o app pode fazer no celular

Permissões: internet, localização (para navegar) e pedir instalação de atualizações. Ele não lê contatos, mensagens, arquivos, câmera ou microfone. Os prints são lidos no próprio celular e não são enviados a lugar nenhum. A rota e os endereços aprendidos ficam só no celular e não vão para backup na nuvem.

Para os endereços, o app consulta ViaCEP, OpenStreetMap e (se você colocar a chave) Mapbox, enviando só o endereço da parada. Para as rotas, envia só as coordenadas.

## Recomendações para o dono do repositório

- Manter a **verificação em duas etapas** (2FA) ligada na conta do GitHub, de preferência com chave de acesso (passkey) ou app autenticador.
- Não aprovar pull requests de terceiros sem ler o que mudou, principalmente em `.github/workflows/` e `Updater.kt`.
- Guardar a cópia da chave de assinatura (`rotalivre-release.jks` e a senha) num lugar privado. Se ela se perder, versões novas não instalam por cima: cada pessoa precisa desinstalar e instalar de novo.

## Encontrou um problema de segurança?

Abra uma issue sem detalhes técnicos públicos pedindo contato, ou use "Report a vulnerability" na aba Security do repositório.
