#!/bin/sh
# Tests MpcClient against an OpenSSH server set up like the MPC (root, no password). Offline.
set -eu
cd "$(dirname "$0")/.."
docker run --rm --platform linux/amd64 --network none -v "$PWD:/p:ro" mpc-exports-build sh -euc '
  E=/media/CARD/MPC-Sample/Samples/User/Export
  mkdir -p "$E/Bridges/sub" /media/EMPTY /media/CARD/MPC-Sample/Projects /media/CARD/Expansions "/media/CARD/System Volume Information" /run/sshd /t
  printf 1 > "$E/old.WAV"; printf 12345 > "$E/Song é.wav"; printf 123 > "$E/Bridges/sub/b [1]*?.wav"
  touch "$E/._Song.wav" "$E/notes.txt" /media/CARD/readme.txt /media/CARD/.hidden
  touch -d 2026-01-01 "$E/old.WAV"; touch -d 2026-02-01 "$E/Song é.wav"; touch -d 2026-03-01 "$E/Bridges/sub/b [1]*?.wav"
  head -c 9000001 /dev/urandom > /t/big.wav
  passwd -d root >/dev/null; ssh-keygen -q -t ed25519 -N "" -f /t/key   # the only host key type on the MPC
  /usr/sbin/sshd -p 2222 -h /t/key -o PermitRootLogin=yes -o PermitEmptyPasswords=yes -o UsePAM=no
  CP=/usr/share/java/jsch.jar:/usr/share/java/bcprov.jar
  javac -encoding UTF-8 -cp $CP -d /t /p/app/src/nl/bart/mpcexports/MpcClient.java /p/app/src/nl/bart/mpcexports/MpcKex.java /p/test/*.java
  java -cp /t:$CP nl.bart.mpcexports.KexTest
  java -Dfile.encoding=UTF-8 -cp /t:$CP ClientTest "$(cut -d" " -f2 /t/key.pub)"'
