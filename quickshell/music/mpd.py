"""Bounded MPD protocol connection shared by setup and playback."""
import socket
from settings import runtime


def quote(value):
    text = str(value)
    if any(c in text for c in "\r\n\0"):
        raise ValueError("Invalid character in MPD argument")
    return '"' + text.replace('\\', '\\\\').replace('"', '\\"') + '"'


class Connection:
    def __init__(self, settings=None, timeout=4):
        settings = settings or runtime()
        self.sock = socket.create_connection((settings.mpd_host, settings.mpd_port), timeout)
        self.reader = self.sock.makefile("r", encoding="utf-8", errors="replace")
        try:
            if not self.reader.readline().startswith("OK MPD "):
                raise ConnectionError("No MPD greeting")
        except Exception:
            self.close()
            raise

    def send(self, command, *args):
        line = " ".join([command, *map(quote, args)])
        self.sock.sendall((line + "\n").encode())

    def response(self):
        result = []
        for line in self.reader:
            if line == "OK\n":
                return result
            if line.startswith("ACK "):
                raise ValueError(line.split("}", 1)[-1].strip())
            key, _, value = line.rstrip("\n").partition(": ")
            result.append((key.lower(), value))
        raise ConnectionError("MPD disconnected")

    def call(self, command, *args):
        self.send(command, *args)
        return self.response()


    def close(self):
        self.reader.close()
        self.sock.close()

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.close()
