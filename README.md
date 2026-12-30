# Disc Compressor

App Android para comprimir, extrair e verificar imagens de disco: CHD, CSO, ZSO, PBP e WBFS.

## Como usar (jogos multidisco)
Consoles: PS1, Saturn, Sega CD, 3DO e PC Engine CD.

1. Nomeie os discos assim: `Jogo (Disc 1)`, `Jogo (Disc 2)`.
2. Toque em **Multidisco**.
3. Escolha **CHD de CD** ou **PBP** (somente PS1, em emuladores).
4. Selecione todos os discos e suas faixas, confira a ordem e toque em **Iniciar**.

## Compilar (Linux)
`./build-chdman.sh` e depois `./build-apk.sh` (variáveis explicadas no script).

## Créditos e licenças
Criado por [Yorimh](https://github.com/Yorimh), com ajuda de IA. Motor CSO/ZSO do Disc-Compressor-Android.
Usa chdman (MAME 0.289), zlib, LZMA SDK (domínio público), FLAC, Zstandard, utf8proc e glibc. Textos em `licencas/`.
