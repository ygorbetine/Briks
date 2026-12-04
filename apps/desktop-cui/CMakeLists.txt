cmake_minimum_required(VERSION 3.20)
project(briks_desktop_cui C)
if(NOT WIN32)
  # Fora do Windows: os testes puros (sem janela, sem CUI) sempre; o executavel completo so com -DBRIKS_LINUX_FULL=ON (CUI com backend X11).
  # A UI usa Win32 em varios arquivos; no Linux o que e portavel compila com o shim src/plat/compat/windows.h e o resto tem a versao Linux em
  # src/plat/linux_ui.c + src/plat/linux_stubs.c (ver docs/PORT-LINUX.md: o que existe e o que ainda nao existe no Linux).
  option(BRIKS_LINUX_FULL "Compilar o executavel completo (briks_cui) no Linux x86_64 (X11/GLX)" OFF)
  message(STATUS "Linux: testes puros (executavel completo: -DBRIKS_LINUX_FULL=ON, X11)")
  enable_testing()
  find_package(Threads REQUIRED)
  function(briks_pure_test name)
    add_executable(${name} ${ARGN})
    target_include_directories(${name} PRIVATE src)
    target_compile_options(${name} PRIVATE -Wall -Wextra -Wno-unused-parameter)
    add_test(NAME ${name} COMMAND ${name})
  endfunction()
  briks_pure_test(briks_richtext_test tests/richtext_test.c src/richtext.c)
  briks_pure_test(briks_sons_test tests/sons_test.c src/sons_util.c)
  briks_pure_test(briks_call_test tests/call_test.c src/callhist.c src/json.c)
  briks_pure_test(briks_nudge_test tests/nudge_test.c)
  briks_pure_test(briks_ppres_test tests/ppres_test.c)
  briks_pure_test(briks_plat_test tests/plat_test.c src/plat/plat_posix.c)
  target_link_libraries(briks_plat_test PRIVATE Threads::Threads)
  if(BRIKS_LINUX_FULL)
    include(FetchContent)
    FetchContent_Declare(cui
      GIT_REPOSITORY https://github.com/yappologistic/CUI.git
      GIT_TAG        e8688b8fd85c7b07afbddbac5fc748a905c12be0
      PATCH_COMMAND  ${CMAKE_COMMAND} -P "${CMAKE_CURRENT_SOURCE_DIR}/patches/apply.cmake")
    set(CUI_PLATFORM x11 CACHE STRING "" FORCE)
    set(CUI_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(CUI_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    FetchContent_MakeAvailable(cui)
    # Fora daqui, por serem Win32/GDI/Media Foundation do começo ao fim: winstate tray toastwin titlebar overlay_host hotkeys_win hotkeys_ovl
    # firewall glass media_preview sons overlay (a versao Linux de cada interface esta em src/plat/linux_stubs.c).
    add_executable(briks_cui src/main.c src/theme.c src/theme_cfg.c src/perf.c src/ui_auth.c src/ui_social.c src/ui_call.c src/app.c src/chat.c src/ginvite.c src/dmcall.c src/ui_history.c src/layout.c src/drag_stack.c src/drag_stack_ui.c src/dock.c src/script.c src/json.c src/backend.c src/core.c src/rtc.c src/profile.c src/msgui.c src/migrate.c src/update.c src/ui_update.c src/settings.c src/themes.c src/account.c src/ui_account.c src/ui_share.c src/ui_cam.c src/ui_voice.c src/hotkeys.c src/hotkeys_rt.c src/netdiag.c src/attach.c src/richtext.c src/ui_friends.c src/ui_groups.c src/notify.c src/storage.c src/settings_data.c src/callhist.c src/volume_ctl.c src/brick.c src/safety.c src/safety_ui.c src/nudge.c src/ppres.c src/intro.c src/annot.c src/board.c src/net_state.c src/accountx.c src/ui_nettest.c src/sons_util.c src/plat/plat_posix.c src/plat/linux_ui.c src/plat/linux_stubs.c)
    target_include_directories(briks_cui PRIVATE src src/plat/compat)
    set(BRIKS_VERSION "1.6.14" CACHE STRING "Versao do app")
    target_compile_definitions(briks_cui PRIVATE BRIKS_APP_VERSION="${BRIKS_VERSION}")
    target_compile_options(briks_cui PRIVATE -Wall -Wno-unused-parameter -Wno-unused-function -Wno-missing-field-initializers)
    target_link_libraries(briks_cui PRIVATE cui m Threads::Threads ${CMAKE_DL_LIBS})
    add_custom_command(TARGET briks_cui POST_BUILD
      COMMAND ${CMAKE_COMMAND} -E copy_directory "${CMAKE_CURRENT_SOURCE_DIR}/assets/login" $<TARGET_FILE_DIR:briks_cui>/assets/login
      COMMAND ${CMAKE_COMMAND} -E copy_directory "${CMAKE_CURRENT_SOURCE_DIR}/assets/logo" $<TARGET_FILE_DIR:briks_cui>/assets/logo
      COMMAND ${CMAKE_COMMAND} -E copy_directory "${CMAKE_CURRENT_SOURCE_DIR}/assets/intro" $<TARGET_FILE_DIR:briks_cui>/assets/intro
      COMMAND ${CMAKE_COMMAND} -E copy_if_different "${CMAKE_CURRENT_SOURCE_DIR}/assets/licenses.txt" $<TARGET_FILE_DIR:briks_cui>/assets/licenses.txt)
    # briks-core (cargo build --release em briks-core) ao lado do executavel
    set(BRIKS_CORE_BIN "${CMAKE_CURRENT_SOURCE_DIR}/briks-core/target/release/briks-core" CACHE FILEPATH "Caminho do briks-core")
    if(EXISTS "${BRIKS_CORE_BIN}")
      add_custom_command(TARGET briks_cui POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_if_different "${BRIKS_CORE_BIN}" $<TARGET_FILE_DIR:briks_cui>/briks-core)
    endif()
  endif()
  return()
endif()
if(WIN32)
  enable_language(RC)   # icone do executavel (src/briks.rc)
endif()

include(FetchContent)
FetchContent_Declare(cui
  GIT_REPOSITORY https://github.com/yappologistic/CUI.git
  GIT_TAG        e8688b8fd85c7b07afbddbac5fc748a905c12be0
  # gancho de render (cui_app_set_render_override) usado por src/glass.c; idempotente
  PATCH_COMMAND  ${CMAKE_COMMAND} -P "${CMAKE_CURRENT_SOURCE_DIR}/patches/apply.cmake")
FetchContent_MakeAvailable(cui)

add_executable(briks_cui WIN32 src/main.c src/theme.c src/theme_cfg.c src/perf.c src/ui_auth.c src/ui_social.c src/ui_call.c src/app.c src/chat.c src/ginvite.c src/dmcall.c src/ui_history.c src/layout.c src/drag_stack.c src/drag_stack_ui.c src/dock.c src/script.c src/glass.c src/json.c src/backend.c src/core.c src/plat/plat_win32.c src/rtc.c src/profile.c src/msgui.c src/migrate.c src/update.c src/ui_update.c src/settings.c src/themes.c src/account.c src/ui_account.c src/ui_share.c src/ui_cam.c src/ui_voice.c src/hotkeys.c src/hotkeys_rt.c src/netdiag.c src/attach.c src/richtext.c src/ui_friends.c src/ui_groups.c src/winstate.c src/tray.c src/notify.c src/hotkeys_win.c src/storage.c src/settings_data.c src/overlay_host.c src/callhist.c src/firewall.c src/media_preview.c src/volume_ctl.c src/brick.c src/safety.c src/safety_ui.c src/nudge.c src/ppres.c src/toastwin.c src/intro.c)
target_sources(briks_cui PRIVATE src/annot.c src/board.c)   # anotações nas transmissões e Board da sala
target_sources(briks_cui PRIVATE src/net_state.c src/accountx.c src/titlebar.c src/hotkeys_ovl.c src/ui_nettest.c src/sons.c src/sons_util.c)   # estado da internet e faixa offline
if(WIN32)
endif()
if(MSVC)
  target_compile_options(briks_cui PRIVATE /utf-8)
endif()
target_link_libraries(briks_cui PRIVATE cui mfplat mfreadwrite mfuuid propsys comdlg32 winmm winhttp bcrypt crypt32 shell32 opengl32 ws2_32 iphlpapi ole32 uuid advapi32 user32 gdi32)

# Abertura animada (WebM VP9 com alfa): usa a libvpx que o briks-core já compila (scripts/build-vpx.ps1). Sem ela (-NoVpx) o app compila sem a abertura.
set(BRIKS_VPX_LIB "${CMAKE_CURRENT_SOURCE_DIR}/briks-core/vendor/vpx/libvpx.lib")
if(EXISTS "${BRIKS_VPX_LIB}")
  target_compile_definitions(briks_cui PRIVATE BRIKS_INTRO_VPX=1)
  target_include_directories(briks_cui PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/third_party")
  target_link_libraries(briks_cui PRIVATE "${BRIKS_VPX_LIB}")
endif()

# Logos do login (Google e Discord) ao lado do executável.
add_custom_command(TARGET briks_cui POST_BUILD
  COMMAND ${CMAKE_COMMAND} -E copy_directory "${CMAKE_CURRENT_SOURCE_DIR}/assets/login" $<TARGET_FILE_DIR:briks_cui>/assets/login
  COMMAND ${CMAKE_COMMAND} -E copy_directory "${CMAKE_CURRENT_SOURCE_DIR}/assets/logo" $<TARGET_FILE_DIR:briks_cui>/assets/logo
  COMMAND ${CMAKE_COMMAND} -E copy_directory "${CMAKE_CURRENT_SOURCE_DIR}/assets/intro" $<TARGET_FILE_DIR:briks_cui>/assets/intro
  COMMAND ${CMAKE_COMMAND} -E copy_if_different "${CMAKE_CURRENT_SOURCE_DIR}/assets/licenses.txt" $<TARGET_FILE_DIR:briks_cui>/assets/licenses.txt)

# Copia o backend local (briks-desktop-backend.exe) para ao lado do executável.
set(BRIKS_BACKEND_EXE "" CACHE FILEPATH "Caminho do briks-desktop-backend.exe")
if(NOT BRIKS_BACKEND_EXE AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../desktop-backend/target/release/briks-desktop-backend.exe")
  set(BRIKS_BACKEND_EXE "${CMAKE_CURRENT_SOURCE_DIR}/../../desktop-backend/target/release/briks-desktop-backend.exe")
endif()
if(BRIKS_BACKEND_EXE AND EXISTS "${BRIKS_BACKEND_EXE}")
  add_custom_command(TARGET briks_cui POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E make_directory $<TARGET_FILE_DIR:briks_cui>/backend
    COMMAND ${CMAKE_COMMAND} -E copy_if_different "${BRIKS_BACKEND_EXE}" $<TARGET_FILE_DIR:briks_cui>/backend/briks-desktop-backend.exe)
endif()

# Copia o briks-core.exe (cargo build --release em briks-core) para ao lado do executável.
set(BRIKS_CORE_EXE "${CMAKE_CURRENT_SOURCE_DIR}/briks-core/target/release/briks-core.exe" CACHE FILEPATH "Caminho do briks-core.exe")
if(EXISTS "${BRIKS_CORE_EXE}")
  add_custom_command(TARGET briks_cui POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E copy_if_different "${BRIKS_CORE_EXE}" $<TARGET_FILE_DIR:briks_cui>/briks-core.exe)
endif()

set(BRIKS_VERSION "1.6.14" CACHE STRING "Versao do app (usada pelo atualizador; o instalador recebe a sua em scripts/build-installer.ps1)")
option(BRIKS_UPDATE_DEFAULT_ON "Atualizacao automatica ligada por padrao no app instalado (build do instalador)" OFF)
target_compile_definitions(briks_cui PRIVATE BRIKS_APP_VERSION="${BRIKS_VERSION}")
if(WIN32)   # ícone + recurso de versão (CompanyName, LegalCopyright...) gerados a partir de BRIKS_VERSION
  string(REGEX MATCHALL "[0-9]+" _bv "${BRIKS_VERSION}")
  list(LENGTH _bv _bvn)
  while(_bvn LESS 4)
    list(APPEND _bv 0)
    list(LENGTH _bv _bvn)
  endwhile()
  list(GET _bv 0 _v0)
  list(GET _bv 1 _v1)
  list(GET _bv 2 _v2)
  list(GET _bv 3 _v3)
  set(BRIKS_VER_COMMA "${_v0},${_v1},${_v2},${_v3}")
  set(BRIKS_ICON_PATH "${CMAKE_CURRENT_SOURCE_DIR}/assets/briks.ico")
  configure_file(src/briks.rc.in "${CMAKE_CURRENT_BINARY_DIR}/briks.rc" @ONLY)
  target_sources(briks_cui PRIVATE "${CMAKE_CURRENT_BINARY_DIR}/briks.rc")
  # o .rc embute assets/briks.ico: sem esta dependência o Ninja não recompila o recurso quando só o .ico muda
  set_source_files_properties("${CMAKE_CURRENT_BINARY_DIR}/briks.rc" PROPERTIES OBJECT_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/assets/briks.ico")
endif()
if(BRIKS_UPDATE_DEFAULT_ON)
  target_compile_definitions(briks_cui PRIVATE BRIKS_UPDATE_DEFAULT_ON=1)
endif()
add_executable(briks_smoke tests/smoke.c src/hotkeys.c src/netdiag.c src/update.c src/backend.c src/json.c src/layout.c src/drag_stack.c src/core.c src/plat/plat_win32.c)
target_link_libraries(briks_smoke PRIVATE winhttp bcrypt crypt32 shell32 ws2_32 iphlpapi)
add_executable(briks_groups_test tests/groups_test.c src/json.c)
target_link_libraries(briks_groups_test PRIVATE cui bcrypt shell32 user32 gdi32 opengl32)
add_executable(briks_profile_test tests/profile_test.c src/json.c)
target_compile_options(briks_profile_test PRIVATE /utf-8)
target_link_libraries(briks_profile_test PRIVATE cui bcrypt shell32 user32 gdi32 opengl32)
# briks_smoke fica na mesma pasta do briks_cui e ja enxerga backend/ ao lado (sem copia)

add_executable(briks_sys_test tests/sys_test.c)   # janela/sistema: geometria, avisos, não lidas, WAV, ícone, registro isolado (sem janela)
target_compile_options(briks_sys_test PRIVATE /utf-8)
target_link_libraries(briks_sys_test PRIVATE advapi32)
add_executable(briks_richtext_test tests/richtext_test.c src/richtext.c)   # texto das mensagens: sem janela

add_executable(briks_sons_test tests/sons_test.c src/sons_util.c)   # logica pura do painel de sons: sem janela
target_compile_options(briks_sons_test PRIVATE /utf-8)

add_executable(briks_call_test tests/call_test.c src/callhist.c src/json.c)   # logica pura da chamada (historico, grade, rede): sem janela
target_compile_options(briks_call_test PRIVATE /utf-8)

# Overlay: janela sempre no topo, sem foco, cliques passando (segundo executável, sem dependências).
add_executable(briks_overlay WIN32 src/overlay.c)
target_compile_options(briks_overlay PRIVATE /utf-8)
target_link_libraries(briks_overlay PRIVATE user32 gdi32 shell32)

add_executable(briks_accountx_test tests/accountx_test.c)
target_compile_options(briks_accountx_test PRIVATE /utf-8)
target_link_libraries(briks_accountx_test PRIVATE cui bcrypt shell32 user32 gdi32 opengl32 ws2_32)
# Atalhos: texto <-> tecla e RegisterHotKey de verdade (teste curto, desfeito no fim).
add_executable(briks_hotkey_test tests/hotkey_test.c src/hotkeys.c src/hotkeys_win.c)
target_compile_options(briks_hotkey_test PRIVATE /utf-8)
target_link_libraries(briks_hotkey_test PRIVATE user32)

add_executable(briks_nudge_test tests/nudge_test.c)   # chamar atenção: limites, Não perturbar e decisão do efeito (sem janela)
target_compile_options(briks_nudge_test PRIVATE /utf-8)

add_executable(briks_plat_test tests/plat_test.c src/plat/plat_win32.c)   # camada de plataforma: processo filho, pastas, config, threads (sem janela)
target_compile_options(briks_plat_test PRIVATE /utf-8)

add_executable(briks_ppres_test tests/ppres_test.c)   # online/offline entre amigos: validade e limite de respostas (sem janela)
target_compile_options(briks_ppres_test PRIVATE /utf-8)

add_executable(briks_safety_test tests/safety_test.c src/safety.c src/json.c)   # cobertura de transmissões de desconhecidos e registro de denúncias: sem janela
target_compile_options(briks_safety_test PRIVATE /utf-8)
target_link_libraries(briks_safety_test PRIVATE cui bcrypt shell32 user32 gdi32 opengl32)
