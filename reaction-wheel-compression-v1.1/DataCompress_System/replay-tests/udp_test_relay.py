"""Test-only UDP port relay, preserving real receiver receipts byte for byte."""
import json,socket
with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as sock:
    sock.bind(('127.0.0.1',19032));pending={};print('READY 19032 -> 19031',flush=True)
    while True:
        wire,peer=sock.recvfrom(65535)
        try:p=json.loads(wire);key=(p['runId'],p['packetSeq'])
        except (ValueError,KeyError):continue
        if p.get('type')=='cubli.telemetry':
            pending[key]=peer;sock.sendto(wire,('127.0.0.1',19031))
        elif p.get('type')=='cubli.receipt' and key in pending:
            sock.sendto(wire,pending[key])
        if len(pending)>2000:pending.pop(next(iter(pending)))
