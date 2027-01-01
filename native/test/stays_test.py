#!/usr/bin/env python3
"""The TV has to stay in the list of Apple devices, and has to keep answering after trouble.

Usage: stays_test.py <receiver binary>
"""
import os, resource, socket, struct, subprocess, sys, tempfile, time


def listener():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
    s.bind(("", 5353))
    s.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, struct.pack("4s4s", socket.inet_aton("224.0.0.251"), bytes(4)))
    s.settimeout(0.3)
    return s


def announcements(s, seconds):
    n, end = 0, time.time() + seconds
    while time.time() < end:
        try:
            data = s.recv(2000)
        except socket.timeout:
            continue
        n += data[2] & 0x80 != 0 and b"_airplay" in data and b"AirCast test" in data
    return n


def answers(port):
    with socket.create_connection(("127.0.0.1", port), 5) as c:
        c.sendall(b"GET /info RTSP/1.0\r\nCSeq: 1\r\nContent-Length: 0\r\n\r\n")
        return b" 200 " in c.recv(100)


with tempfile.TemporaryDirectory(prefix="aircast-stays-") as out:
    ears = listener()
    p = subprocess.Popen([sys.argv[1], out], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
    port = int(p.stdout.readline().split()[1])
    announcements(ears, 1)  # those of the start
    n = announcements(ears, 7)  # nobody asks
    assert n >= 2, f"it announced itself {n} times only"
    print("ok   announces itself again and again")

    assert answers(port)
    time.sleep(0.5)
    limits = resource.prlimit(p.pid, resource.RLIMIT_NOFILE)
    resource.prlimit(p.pid, resource.RLIMIT_NOFILE, (len(os.listdir(f"/proc/{p.pid}/fd")), limits[1]))
    with socket.create_connection(("127.0.0.1", port), 5):  # which the receiver cannot take now
        time.sleep(1)
    resource.prlimit(p.pid, resource.RLIMIT_NOFILE, limits)
    assert answers(port), "one refused connection ended it"
    print("ok   still answers after a connection it could not take")
    p.terminate()
    assert p.wait(20) == 0, f"it ended with {p.returncode}"
