# KHANDAQ (task 18, I1; docs/DESIGN-spaces.md 5.2, F4): libsodium 1.0.18, the commit Android builds
# (khandaq-android-trifa/circle_scripts/deps.sh, _LIBSODIUM_COMMIT_), in place of the 1.0.12 of the CocoaPods trunk,
# which stops there and has no Argon2id. The lock vault needs Argon2id v1.3 and XChaCha20-Poly1305 from it.
#
# The source is the git repository on github.com at that commit, which git checks by its id; nothing else is fetched.
# A checkout of the repository has no configure, and the build needs only one file of it: version.h, written here
# from version.h.in with the values configure.ac gives 1.0.18 (VERSION 1.0.18, library version 10.3, not minimal).
# The rest is configured as the 1.0.12 pod was: the HAVE_ defines of the xcconfig, the portable C code (no assembly).
Pod::Spec.new do |s|
  s.name     = 'libsodium'
  s.version  = '1.0.18'
  s.summary  = 'Sodium is a portable, cross-compilable, installable, packageable, API-compatible version of NaCl.'
  s.homepage = 'https://github.com/jedisct1/libsodium'
  s.license  = { :type => 'ISC', :file => 'LICENSE' }
  s.authors  = { 'Frank Denis' => 'j@pureftpd.org' }
  s.source   = {
    :git    => 'https://github.com/jedisct1/libsodium.git',
    :commit => '45b09a607d596e40adbff9ab812e47d85175c053'
  }

  s.prepare_command = <<-CMD
    set -e
    sed -e 's/@VERSION@/1.0.18/' \
        -e 's/@SODIUM_LIBRARY_VERSION_MAJOR@/10/' \
        -e 's/@SODIUM_LIBRARY_VERSION_MINOR@/3/' \
        -e 's/@SODIUM_LIBRARY_MINIMAL_DEF@//' \
        src/libsodium/include/sodium/version.h.in > src/libsodium/include/sodium/version.h
  CMD

  s.ios.deployment_target = '15.0'
  s.osx.deployment_target = '10.13'
  s.requires_arc = false
  s.source_files = 'src/libsodium/**/*.{c,h,data}'
  s.public_header_files = 'src/libsodium/include/sodium/**/*.h'
  s.xcconfig = {
    'HEADER_SEARCH_PATHS' => '"$(PODS_ROOT)/libsodium/src/libsodium/include/sodium" "$(PODS_ROOT)/libsodium/src/libsodium/include"',
    'OTHER_CFLAGS' => '-DNATIVE_LITTLE_ENDIAN=1 -DHAVE_MADVISE -DHAVE_MMAP -DHAVE_MPROTECT -DHAVE_POSIX_MEMALIGN -DHAVE_WEAK_SYMBOLS'
  }
end
