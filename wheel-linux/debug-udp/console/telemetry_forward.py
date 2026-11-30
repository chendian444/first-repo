"""One-way copy of already received status datagrams. Never sends RC commands."""
import os
import socket
class StatusForwarder:
    def __init__(self):
        self.target=(os.environ.get('CUBLI_TELEMETRY_HOST','127.0.0.1'),int(os.environ.get('CUBLI_TELEMETRY_PORT','9010')))
        self.enabled=os.environ.get('CUBLI_TELEMETRY_ENABLE','1')=='1'
        self.sock=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);self.sock.setblocking(False)
        self.sent=0;self.errors=0
    def forward(self,payload):
        if not self.enabled:return
        try:self.sock.sendto(payload,self.target);self.sent+=1
        except OSError:self.errors+=1
