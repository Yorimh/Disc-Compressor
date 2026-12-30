<p align="center"><img src="logo-disc.png" width="140"></p>

# Disc Compressor

Um aplicativo Android que compacta imagens de disco de vários consoles direto no celular.

## Formatos
- CHD: PS1, PS2, PSP, Dreamcast, Saturn, Sega CD, 3DO, Neo Geo CD e PC Engine CD
- CSO e ZSO: PSP e PS2
- PBP: PS1, para emuladores
- WBFS: Wii

## Capturas de tela
<img src="docs/prints/1.png" width="240"> <img src="docs/prints/2.png" width="240"> <img src="docs/prints/3.png" width="240">

## Recursos
- Comprime, extrai e verifica
- Modo multidisco, com lista .m3u ou PBP único
- Arquivos ou pasta inteira
- 4 níveis de compressão e escolha de núcleos do processador para acelerar compressão em massa (CHD)
- Segundo plano e cancelamento
- Temas, Material You e suporte a 8 idiomas

## Como usar

### Comprimir
1. Toque em **Comprimir** e em **Arquivos** ou **Pasta inteira**.
2. Escolha CHD, CSO, ZSO, PBP ou WBFS e o nível, se disponível.
3. Selecione os arquivos. Em CUE ou GDI, inclua **todas as faixas**.
4. Toque em **Iniciar**. Em Arquivos, escolha a pasta de saída.

### Extrair
1. Toque em **Extrair**.
2. Selecione CHD, CSO, ZSO, PBP, WBFS ou uma pasta.
3. Toque em **Iniciar**.

CHD de CD vira CUE/BIN ou GDI; CHD de DVD, CSO, ZSO e WBFS viram ISO; PBP vira CUE/BIN.

### Verificar
1. Toque em **Verificar**.
2. Selecione CHD, CSO, ZSO ou uma pasta.
3. Toque em **Iniciar**. O app confere se o arquivo pode ser lido, sem alterá-lo.

### Jogos multidisco
1. Nomeie os discos assim: `Jogo (Disc 1)`, `Jogo (Disc 2)`.
2. Toque em **Multidisco** e escolha **CHD de CD** ou **PBP**.
3. Selecione todos os discos e suas faixas.
4. Confira a ordem; use **▲** para mudar.
5. Toque em **Iniciar**.

- **CHD:** gera um arquivo por disco e uma lista **.m3u**. Abra o .m3u no emulador.
- **PBP:** junta até 5 discos em um arquivo. Cada disco precisa de um único BIN.

## Situação
Projeto em testes. Nem todos os consoles e formatos foram testados em emuladores, então guarde os originais, se caso encontrar algum bug abre uma issue. 

## Compilar (Linux)
`./build-chdman.sh` e depois `./build-apk.sh` (variáveis explicadas no script).

## Avisos
Use apenas dumps descriptografados dos seus próprios jogos. Guarde os originais até testar o `.zcci` no emulador.

## Créditos e licenças
Criado por [Yorimh](https://github.com/Yorimh), com ajuda de IA. Motor CSO/ZSO do Disc-Compressor-Android.
Usa o chdman (MAME 0.289), zlib, LZMA SDK (domínio público), FLAC, Zstandard, utf8proc e glibc. Textos em `licencas/`.
