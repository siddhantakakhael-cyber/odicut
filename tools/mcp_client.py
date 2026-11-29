#!/usr/bin/env python3
"""Small Streamable HTTP MCP client for the optional OdiCut loopback server.

Forward with: adb forward tcp:8765 tcp:8765
Set ODICUT_MCP_TOKEN in your environment. No token is logged or saved.
"""
import argparse
import json
import os
import urllib.request

URL = 'http://127.0.0.1:8765/mcp'

def request(payload, token, session=None):
    headers = {'Content-Type': 'application/json', 'Accept': 'application/json, text/event-stream', 'Authorization': 'Bearer ' + token}
    if session:
        headers['Mcp-Session-Id'] = session
        headers['MCP-Protocol-Version'] = '2025-03-26'
    req = urllib.request.Request(URL, data=json.dumps(payload).encode(), headers=headers, method='POST')
    with urllib.request.urlopen(req, timeout=10) as response:
        data = response.read()
        return (json.loads(data) if data else None, response.headers.get('Mcp-Session-Id'))

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('tool', nargs='?', default='get_project')
    parser.add_argument('--args', default='{}', help='JSON object of tool arguments')
    args = parser.parse_args()
    token = os.environ.get('ODICUT_MCP_TOKEN')
    if not token:
        raise SystemExit('Set ODICUT_MCP_TOKEN to the token shown in OdiCut.')
    result, session = request({'jsonrpc': '2.0', 'id': 1, 'method': 'initialize', 'params': {'protocolVersion': '2025-03-26', 'capabilities': {}, 'clientInfo': {'name': 'odicut-python', 'version': '1'}}}, token)
    if not session or 'error' in result:
        raise SystemExit('MCP initialization failed')
    request({'jsonrpc': '2.0', 'method': 'notifications/initialized'}, token, session)
    result, _ = request({'jsonrpc': '2.0', 'id': 2, 'method': 'tools/call', 'params': {'name': args.tool, 'arguments': json.loads(args.args)}}, token, session)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    req = urllib.request.Request(URL, method='DELETE', headers={'Authorization': 'Bearer ' + token, 'Mcp-Session-Id': session})
    with urllib.request.urlopen(req, timeout=10):
        pass

if __name__ == '__main__':
    main()
