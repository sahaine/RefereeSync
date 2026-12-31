import asyncio,subprocess,json,secrets
# Optional live smoke test: requires Python websockets and curl. Creates a test room that expires in 7 days.
from websockets.asyncio.client import connect
from websockets.exceptions import InvalidStatus
base='https://refereesync.flaretraining.co.uk'
r=json.loads(subprocess.check_output(['curl','-fsS','-X','POST',base+'/v1/rooms']))
room,key=r['room'],r['hostKey']; guest=secrets.token_hex(32).upper()
url='wss://refereesync.flaretraining.co.uk/v1/socket'
def headers(role,k):return {'X-Room':room,'X-Role':role,'Authorization':'Bearer '+k}
async def main():
 try:
  async with connect(url,additional_headers=headers('H',guest),open_timeout=20):pass
  raise Exception('bad host key accepted')
 except InvalidStatus as e:print('wrong host rejected',e.response.status_code)
 async with connect(url,additional_headers=headers('H',key),open_timeout=20) as h:
  print('host',await asyncio.wait_for(h.recv(),10))
  async with connect(url,additional_headers=headers('C',guest),open_timeout=20) as c:
   print('paired',await asyncio.wait_for(h.recv(),10),await asyncio.wait_for(c.recv(),10))
   await h.send(b'abc');assert await c.recv()==b'abc'
   await c.send(b'xyz');assert await h.recv()==b'xyz'
   print('bidirectional bytes PASS')
  try: await asyncio.wait_for(h.recv(),10)
  except Exception as e: print('peer close',type(e).__name__)
asyncio.run(main())
