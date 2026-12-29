cmake_minimum_required(VERSION 3.18)
project(aircast C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 14)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
get_filename_component(TP "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party" ABSOLUTE)

# --- OpenSSL (libcrypto only) ---
if(ANDROID)
  set(OSSL "${TP}/openssl/${ANDROID_ABI}")
  if(NOT EXISTS "${OSSL}/lib/libcrypto.a")
    message(FATAL_ERROR "Missing ${OSSL}/lib/libcrypto.a - run third_party/build-openssl.sh first")
  endif()
  add_library(crypto STATIC IMPORTED)
  set_target_properties(crypto PROPERTIES IMPORTED_LOCATION "${OSSL}/lib/libcrypto.a"
      INTERFACE_INCLUDE_DIRECTORIES "${OSSL}/include")
else()
  find_package(OpenSSL REQUIRED)
  add_library(crypto ALIAS OpenSSL::Crypto)
endif()

# --- libplist (C API) ---
file(GLOB PLIST_SRC "${TP}/libplist/src/*.c" "${TP}/libplist/libcnary/*.c")
add_library(plist STATIC ${PLIST_SRC})
target_include_directories(plist PUBLIC "${TP}/libplist/include"
    PRIVATE "${TP}/libplist/libcnary/include" "${TP}/libplist/src")
target_compile_definitions(plist PRIVATE PACKAGE_VERSION="2.6.0" LIBPLIST_STATIC _GNU_SOURCE
    HAVE_STRNDUP HAVE_GMTIME_R HAVE_LOCALTIME_R HAVE_TIMEGM HAVE_STRPTIME HAVE_MEMMEM
    HAVE_TM_TM_GMTOFF HAVE_TM_TM_ZONE HAVE_ATTRIBUTE_CONSTRUCTOR)
target_compile_options(plist PRIVATE -w)

# --- AirPlay receiver (UxPlay lib) ---
set(UX "${TP}/uxplay-lib")
file(GLOB UX_SRC "${UX}/*.c" "${UX}/playfair/*.c" "${UX}/fairplay_v2/*.c" "${UX}/llhttp/*.c" "${UX}/mdnsd/*.c")
add_library(airplay STATIC ${UX_SRC})
target_include_directories(airplay PUBLIC "${UX}" "${UX}/playfair" "${UX}/fairplay_v2" "${UX}/llhttp" "${UX}/mdnsd")
target_compile_definitions(airplay PRIVATE _GNU_SOURCE _REENTRANT NOHOLD PLIST_210 PLIST_230
    OPENSSL_API_COMPAT=0x10101000L)
# The FairPlay code relies on wrapping signed arithmetic.
target_compile_options(airplay PRIVATE -w -fwrapv -fno-strict-aliasing)
target_link_libraries(airplay PUBLIC plist crypto)

# --- AirCast bridge ---
add_library(acbridge STATIC airplay_server.c)
target_include_directories(acbridge PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}")
target_compile_options(acbridge PRIVATE -Wall -Wextra)
target_link_libraries(acbridge PUBLIC airplay)

if(ANDROID)
  add_library(aircast SHARED jni.cpp)
  target_compile_options(aircast PRIVATE -Wall -Wextra)
  target_link_libraries(aircast PRIVATE acbridge log)
  target_link_options(aircast PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
else()
  find_package(Threads REQUIRED)
  target_link_libraries(acbridge PUBLIC Threads::Threads m)
endif()
