{ pkgs ? import <nixpkgs> { } }:
# KHANDAQ (review of #240, 29.11.2026): and SpeexDSP, the echo canceller of calls, which the qTox of
# nixpkgs does not take.
pkgs.mkShell {
  inputsFrom = with pkgs; [ qtox ];
  buildInputs = with pkgs; [ speexdsp ];
}
