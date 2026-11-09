"""Owned Windows TCP abort helper; not a business cancellation signal.
ABI: https://learn.microsoft.com/en-us/windows/win32/api/winsock/ns-winsock-linger
Behavior: https://learn.microsoft.com/en-us/windows/win32/api/winsock/nf-winsock-closesocket
Python: https://docs.python.org/3.12/library/socket.html#socket.socket.setsockopt
"""
import ctypes,os,socket
class WindowsLinger(ctypes.Structure):
 _fields_=[('l_onoff',ctypes.c_ushort),('l_linger',ctypes.c_ushort)]
def abort_owned_socket(connection):
 if os.name!='nt':raise RuntimeError('OWNED_ABORT_WINDOWS_ONLY')
 value=WindowsLinger(1,0);assert ctypes.sizeof(value)==4
 connection.setsockopt(socket.SOL_SOCKET,socket.SO_LINGER,bytes(value))
 actual=WindowsLinger.from_buffer_copy(connection.getsockopt(socket.SOL_SOCKET,socket.SO_LINGER,ctypes.sizeof(value)))
 assert actual.l_onoff==1 and actual.l_linger==0
 connection.close()
 return dict(platform='windows',option='SO_LINGER',structureBytes=ctypes.sizeof(value),l_onoff=actual.l_onoff,l_linger=actual.l_linger,scope='Abort only this owned client socket; no CancelTask call')
