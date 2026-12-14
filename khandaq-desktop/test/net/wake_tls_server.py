#!/usr/bin/env python3
"""A relay of the tests of test_wakerelay (NOT-03): HTTPS on 127.0.0.1 with a certificate the test made, answering every
request with one status. It prints "port N" once it listens, then one line per request: "request METHOD PATH".

    python3 -I wake_tls_server.py CERT KEY STATUS

Standard library only. It stops when its standard input closes (the test ends it).
"""
import http.server
import ssl
import sys
import threading


def main(argv):
    cert, key, status = argv[0], argv[1], int(argv[2])

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def answer(self):
            length = int(self.headers.get("Content-Length") or 0)
            if length:
                self.rfile.read(length)
            print("request %s %s" % (self.command, self.path), flush=True)
            body = b'{"success":1}'
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body)

        do_GET = answer
        do_POST = answer

        def log_message(self, *args):
            pass

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert, key)
    server.socket = context.wrap_socket(server.socket, server_side=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    print("port %d" % server.server_address[1], flush=True)
    sys.stdin.read()
    server.shutdown()
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
