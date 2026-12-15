cmake_minimum_required(VERSION 3.22.1)
project(saimocofre C)
# SAIMO_CHAVES_DIR: pasta com o cabeçalho gerado no build a partir do arquivo de chaves.
add_library(saimocofre SHARED cofre.c)
target_include_directories(saimocofre PRIVATE ${SAIMO_CHAVES_DIR})
target_compile_options(saimocofre PRIVATE -Os -fvisibility=hidden -ffunction-sections -fdata-sections)
# 16 KB: exigência da Google Play.
target_link_options(saimocofre PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -s)
