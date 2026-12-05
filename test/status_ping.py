#!/usr/bin/env python3
"""Minecraft 服务器状态 ping，用于验证代理的 status 转发。"""
import json
import socket
import struct
import sys


def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def read_varint(sock):
    num = 0
    shift = 0
    while True:
        b = sock.recv(1)
        if not b:
            raise EOFError
        b = b[0]
        num |= (b & 0x7F) << shift
        if not (b & 0x80):
            return num
        shift += 7


def read_bytes(sock, n):
    data = b""
    while len(data) < n:
        chunk = sock.recv(n - len(data))
        if not chunk:
            raise EOFError
        data += chunk
    return data


def read_packet(sock):
    length = read_varint(sock)
    return read_bytes(sock, length)


def read_string(data, i):
    length = 0
    shift = 0
    while True:
        b = data[i]
        i += 1
        length |= (b & 0x7F) << shift
        if not (b & 0x80):
            break
        shift += 7
    return data[i:i + length].decode("utf-8"), i + length


host = sys.argv[1]
port = int(sys.argv[2])
virtual = sys.argv[3] if len(sys.argv) > 3 else host

sock = socket.create_connection((host, port), timeout=10)
sock.settimeout(10)

address = virtual.encode("utf-8")
handshake = (
    varint(0x00)
    + varint(777)
    + varint(len(address)) + address
    + struct.pack(">H", port)
    + varint(1)
)
sock.sendall(varint(len(handshake)) + handshake)
sock.sendall(varint(1) + b"\x00")  # status request

payload = read_packet(sock)
print("status packet length:", len(payload))
pid = payload[0]
text, _ = read_string(payload, 1)
parsed = json.loads(text)
print("version:", parsed.get("version", {}).get("name"))
print("players:", parsed.get("players", {}).get("online"), "/", parsed.get("players", {}).get("max"))
print("description:", json.dumps(parsed.get("description"), ensure_ascii=False)[:300])
sock.close()
