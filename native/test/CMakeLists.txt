# Runs the AirPlay core on a desktop: cmake -S native/test -B build/native-test && cmake --build build/native-test && ctest --test-dir build/native-test
cmake_minimum_required(VERSION 3.18)
project(aircast_native_test C CXX)
enable_testing()
add_compile_definitions(MDNS_RENEW_SECONDS=2) # a minute in the app
add_subdirectory(.. bridge)
add_executable(receiver receiver.c)
target_link_libraries(receiver PRIVATE acbridge)
# The fake sender needs the same FairPlay key derivation the receiver uses.
add_library(playfair_test SHARED ../../third_party/uxplay-lib/playfair/hand_garble.c
    ../../third_party/uxplay-lib/playfair/modified_md5.c ../../third_party/uxplay-lib/playfair/omg_hax.c
    ../../third_party/uxplay-lib/playfair/playfair.c ../../third_party/uxplay-lib/playfair/sap_hash.c)
target_compile_options(playfair_test PRIVATE -w -fno-sanitize=all)
target_link_options(playfair_test PRIVATE -fno-sanitize=all)
add_test(NAME airplay_mirror COMMAND python3 "${CMAKE_CURRENT_SOURCE_DIR}/fake_sender.py"
    $<TARGET_FILE:receiver> $<TARGET_FILE:playfair_test>)
add_test(NAME airplay_fuzz COMMAND python3 "${CMAKE_CURRENT_SOURCE_DIR}/fuzz.py" $<TARGET_FILE:receiver> 10)
add_test(NAME airplay_stays COMMAND python3 "${CMAKE_CURRENT_SOURCE_DIR}/stays_test.py" $<TARGET_FILE:receiver>)
add_test(NAME airplay_attacks COMMAND python3 "${CMAKE_CURRENT_SOURCE_DIR}/attack_test.py" $<TARGET_FILE:receiver>)
