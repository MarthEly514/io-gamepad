"""Starts an installed receiver and checks that a phone would find it:  check.py iopad -launch"""
import socket
import subprocess
import sys
import time

program = subprocess.Popen(sys.argv[1:])
phone = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
phone.settimeout(1)
answer = b""
end = time.monotonic() + 60
while not answer.startswith(b"GP!") and time.monotonic() < end and program.poll() is None:
    try:
        phone.sendto(b"GP?", ("127.0.0.1", 45454))
        answer = phone.recv(300)
    except OSError:  # not listening yet
        time.sleep(0.5)
running = program.poll() is None
program.terminate()
program.wait(10)
if not (running and answer.startswith(b"GP!")):
    sys.exit(f"{sys.argv[1:]} didn't answer")
print(f"{sys.argv[1:]} answered as {answer[3:].decode()}")
