# KHANDAQ (parity CNT-03): quirc finds and reads the QR codes of a picture
# (src/model/air/airqr.cpp).
# LICENSE and lib/ are upstream's, byte for byte, at the commit SOURCE names. What they need is said
# here and not written into them, and a changed one stops the configure: take a fix from upstream,
# with its commit in SOURCE and its sums in SHA256SUMS.

file(STRINGS "${CMAKE_CURRENT_SOURCE_DIR}/SHA256SUMS" QUIRC_SUMS)
foreach(_sum IN LISTS QUIRC_SUMS)
  if(NOT _sum MATCHES "^([0-9a-f]+)  (.+)$")
    message(FATAL_ERROR "third_party/quirc/SHA256SUMS: cannot read '${_sum}'")
  endif()
  set(_expected "${CMAKE_MATCH_1}")
  set(_file "${CMAKE_MATCH_2}")
  file(SHA256 "${CMAKE_CURRENT_SOURCE_DIR}/${_file}" _actual)
  if(NOT _actual STREQUAL _expected)
    message(FATAL_ERROR "third_party/quirc/${_file} is not the file SHA256SUMS lists")
  endif()
endforeach()
unset(_sum)
unset(_expected)
unset(_file)
unset(_actual)

add_library(quirc STATIC
  lib/decode.c
  lib/identify.c
  lib/quirc.c
  lib/quirc.h
  lib/quirc_internal.h
  lib/version_db.c)
set_target_properties(quirc PROPERTIES
  AUTOMOC OFF
  AUTORCC OFF
  AUTOUIC OFF
  C_STANDARD 99
  C_STANDARD_REQUIRED ON
  POSITION_INDEPENDENT_CODE ON)
# SYSTEM: the warnings of the app are not for a header that is not ours.
target_include_directories(quirc SYSTEM PUBLIC lib)
# With upstream's 254 regions a screen full of text takes them all before the code is come to.
target_compile_definitions(quirc PRIVATE QUIRC_MAX_REGIONS=65534)
# -w: nor are the warnings. -fwrapv: the position worked out for what is no code may overflow, and
# is checked against the picture after it did; deliberately without qtox::warnings, whose -ftrapv
# would end the app there.
target_compile_options(quirc PRIVATE -w -fwrapv)
if(CMAKE_C_COMPILER_ID MATCHES "Clang")
  # The same, where that position does not fit in an int.
  target_compile_options(quirc PRIVATE -fno-strict-float-cast-overflow)
endif()
if(NOT WIN32 AND NOT HAIKU)
  target_compile_options(quirc PRIVATE -fstack-protector-strong)
endif()
if(UNIX AND NOT APPLE AND NOT HAIKU)
  target_link_libraries(quirc PUBLIC m)
endif()
