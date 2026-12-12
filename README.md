# Rota Livre

Planejador de rotas **gratuito e de código aberto** para quem faz entregas, feito pensando em quem roda pelo **Mercado Livre (Envios Extra)**.

Você tira print da lista de paradas, o app lê os endereços sozinho, monta a melhor ordem e **navega curva a curva dentro do próprio app**, com voz em português. Chegou, tocou em **"Entregue → próxima"**, e ele já começa a levar você para a próxima parada.

Sem assinatura, sem anúncio, sem cadastro.

## Instalar

1. No celular Android, abra a página de [versões (Releases)](https://github.com/brunodalla/rota-livre/releases/latest).
2. Baixe o arquivo **RotaLivre.apk**.
3. Toque no arquivo baixado. Na primeira vez, o Android pede para permitir instalar apps dessa fonte: permita.
4. Abra o Rota Livre e permita o acesso à localização.

Versões novas instalam por cima da antiga, sem perder a rota. A partir da 0.1.6, o próprio app avisa quando sai versão nova (Configurações → Atualizações).

## Como usar

1. **No Envios Extra**, abra a lista de paradas e tire **um print com rolagem** (a maioria dos Android tem: Samsung "Captura de rolagem", Xiaomi "Rolagem", Motorola "Captura longa", Pixel "Capturar mais"). Vários prints normais também funcionam; repetidos são ignorados.
2. **No Rota Livre**, toque em **Importar prints** e escolha as imagens. (Ou, na galeria, selecione os prints → Compartilhar → Rota Livre.)
3. Confira a lista. Paradas com ⚠ amarelo estão aproximadas; com ⚠ vermelho não foram achadas. Toque nelas para corrigir ou **marcar no mapa**.
4. Toque em **Otimizar** e depois em **Iniciar entregas**.
5. O número grande no cartão é o **número do pacote** do Mercado Livre, o mesmo da etiqueta no seu carro. Cada pacote é uma parada, como no print (o 25 e o 25.1 podem ficar em lugares diferentes).

A baixa da entrega continua sendo feita no app do Mercado Livre. O Rota Livre só cuida do caminho.

## Como funciona (tudo grátis)

| Parte | Tecnologia |
|---|---|
| Leitura dos prints | ML Kit (no próprio celular, offline) |
| Endereço → mapa | ViaCEP + Nominatim (OpenStreetMap). Opcional: chave pública do Mapbox, para mais precisão |
| Mapa | MapLibre + OpenFreeMap |
| Rotas e instruções em português | Valhalla (servidor público da FOSSGIS / OpenStreetMap) |
| Melhor ordem | Vizinho mais próximo + 2-opt + or-opt, no celular |
| Voz | Voz do próprio Android |

Nada da sua rota vai para servidor nosso: não existe servidor nosso. A rota fica guardada só no celular.

### Sobre a precisão dos endereços

O OpenStreetMap nem sempre conhece o número de cada casa no Brasil. Quando isso acontece, o app coloca o ponto no meio da rua e marca como **aproximado**. Duas saídas:

- Toque na parada → **Marcar o local no mapa** (fica salvo para aquela rota).
- Crie uma conta grátis em [mapbox.com](https://www.mapbox.com), copie o **token público** (começa com `pk.`) e cole em **Configurações → Chave do Mapbox**. Cada pessoa usa a própria chave.

### Uso justo dos servidores públicos

Os servidores do OpenStreetMap e da FOSSGIS são mantidos por voluntários. O app respeita os limites (1 consulta por segundo no Nominatim) e guarda os resultados. Se um dia muita gente usar, dá para apontar para outro servidor Valhalla em Configurações.

## Para quem programa

Projeto Android em Kotlin + Jetpack Compose. Cada envio para a `main` roda os testes e publica um APK novo em Releases pelo GitHub Actions (`.github/workflows/build.yml`).

```
app/src/main/java/io/github/brunodalla/rotalivre/
  ocr/   leitura dos prints e interpretação dos cartões do Envios Extra
  geo/   geocodificação, cliente Valhalla, otimizador
  nav/   motor de navegação (encaixe no traçado, avisos, recálculo), GPS e voz
  ui/    telas
```

Contribuições são bem-vindas, principalmente formatos de print de outros apps de entrega.

O `app/debug.keystore` é público de propósito: serve só para que versões novas instalem por cima das antigas.

## Licença

MIT. Mapas © colaboradores do OpenStreetMap.
