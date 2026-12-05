#!/usr/bin/env python3
"""模拟 Lunar 的登录握手，验证代理是否走通了目标服的 EncryptionRequest。

用法: python login_probe.py 127.0.0.1 25566 TestRole
"""
import socket
import struct
import sys
import uuid as uuidlib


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
name = sys.argv[3] if len(sys.argv) > 3 else "TestRole"
protocol = int(sys.argv[4]) if len(sys.argv) > 4 else 777

sock = socket.create_connection((host, port), timeout=10)
sock.settimeout(15)

address = b"127.0.0.1"
handshake = (
    varint(0x00)
    + varint(protocol)
    + varint(len(address)) + address
    + struct.pack(">H", port)
    + varint(2)
)
sock.sendall(varint(len(handshake)) + handshake)

name_bytes = name.encode("utf-8")
login_start = varint(0x00) + varint(len(name_bytes)) + name_bytes
if protocol >= 764:
    login_start += uuidlib.uuid4().bytes
elif 759 <= protocol <= 760:
    login_start += b"\x00"
sock.sendall(varint(len(login_start)) + login_start)
print("sent Login Start for", name, "protocol", protocol)

try:
    while True:
        payload = read_packet(sock)
        pid = payload[0]
        print("server packet id:", pid, "length:", len(payload))
        if pid == 0x00:
            text, _ = read_string(payload, 1)
            print("disconnect:", text)
            break
        if pid == 0x02:
            print("login success")
            break
        if pid == 0x01:
            print("encryption request (proxy should handle it internally)")
        if pid == 0x03:
            print("set compression")
        if pid == 0x04:
            print("login plugin request")
except EOFError:
    print("EOF")
except socket.timeout:
    print("timeout")
finally:
    sock.close()
