"""Uses the app on an emulated phone the way its owner would, against a stand-in khata."""
import base64, datetime as dt, os, sqlite3, http.server, json, re, subprocess, sys, threading, time, traceback
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
APK, OUT = sys.argv[1], sys.argv[2]
KEY = bytes(range(32)); TOKEN = 'test-token'; ID = 'app-test01'; days = {}; asked = []; log = open(OUT + '/phone.log', 'w')
def say(*a): print(*a, flush=True); print(*a, file=log, flush=True)
# The couple, as the real server keeps it: who is invited, sealed days, messages for five minutes
duo = {}; shared = {}; msgs = []; mates = {}
def duo_call(a, b):
    me = b['app']
    if a == 'duo_new': duo.clear(); shared.clear(); msgs.clear(); duo.update(owner=me, mate='app-77aa', joined=False); mates['app-77aa'] = 'invite-token'; return 200, {'id': 'app-77aa', 'token': 'invite-token'}
    if not duo: return 409, {'error': 'duo_off'}
    other = duo['mate'] if me == duo['owner'] else duo['owner']
    if a == 'duo_join': mates[me] = b['next']; duo['joined'] = True; return 200, {'ok': True}
    if a == 'duo_end': mates.pop(duo['mate'], None); duo.clear(); shared.clear(); msgs.clear(); return 200, {'ok': True}
    if a == 'duo_get': return 200, {'joined': duo['joined'], 'days': sorted([d for (w, _), d in shared.items() if w == other and d['rev'] > b['since']], key=lambda d: d['rev'])[:50]}
    if not duo['joined']: return 409, {'error': 'duo_waiting'}
    if a == 'duo_put': shared[me, b['day']] = {'day': b['day'], 'iv': b['iv'], 'ct': b['ct'], 'rev': 1 + max([d['rev'] for d in shared.values()], default=0)}; return 200, {'ok': True}
    if a == 'duo_say': msgs.append({'id': b['id'], 'app': me, 'at': time.time(), 'iv': b['iv'], 'ct': b['ct'], 'seen': False}); return 200, {'ok': True}
    if a == 'duo_talk':
        if b.get('look'):
            for m in msgs: m['seen'] = m['seen'] or m['app'] != me
        return 200, {'msgs': [{'id': m['id'], 'mine': m['app'] == me, 'age': int(time.time() - m['at']), 'seen': m['seen'], 'iv': m['iv'], 'ct': m['ct']} for m in msgs if time.time() - m['at'] < 300]}
def lock(key, aad, text): iv = os.urandom(12); return {'iv': base64.b64encode(iv).decode(), 'ct': base64.b64encode(AESGCM(key).encrypt(iv, text.encode(), aad.encode())).decode()}
def unlock(key, aad, x): return AESGCM(key).decrypt(base64.b64decode(x['iv']), base64.b64decode(x['ct']), aad.encode()).decode()
class Fake(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers['Content-Length']))); a = self.path.split('a=')[1]; code, r = 200, {'ok': True}
        mate = mates.get(b.get('app')) == b.get('token') is not None
        if not (b.get('token') == TOKEN and b.get('app') == ID or mate) or self.headers['X-LifeOS'] != '1': code, r = 401, {'error': 'app_unknown'}
        elif a == 'app_food': asked.append(b['text']); r = {'items': [{'name': 'রুটি', 'qty': '২টা', 'kcal': 240, 'protein': 7.5, 'carbs': 46, 'fat': 3}, {'name': 'ডিম ভাজি', 'qty': '১টা', 'kcal': 110, 'protein': 6.5, 'carbs': 1, 'fat': 9}]}
        elif a.startswith('duo_'): code, r = duo_call(a, b)
        elif mate and a == 'app_put': code, r = 403, {'error': 'not_yours'}
        elif a == 'app_put': days[b['day']] = json.loads(AESGCM(KEY).decrypt(base64.b64decode(b['iv']), base64.b64decode(b['ct']), f"{ID}|{b['day']}".encode())); json.dump({'id': ID, 'key': base64.b64encode(KEY).decode(), **b}, open(OUT + '/box.json', 'w'))
        self.send_response(code); self.end_headers(); self.wfile.write(json.dumps(r).encode())
threading.Thread(target=http.server.ThreadingHTTPServer(('127.0.0.1', 8099), Fake).serve_forever, daemon=True).start()
def adb(*a, t=60): return subprocess.run(['adb', *a], capture_output=True, text=True, timeout=t).stdout
def sh(c): return adb('shell', c)
def shot(n): open(f'{OUT}/{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def dump():
    for _ in range(4):
        x = adb('exec-out', 'uiautomator dump /dev/tty')
        if '<hierarchy' in x: return x
        time.sleep(1)
    return ''
def find(text, nth=0, exact=False):
    hits = []
    for m in re.finditer(r'<node [^>]*?>', dump()):
        n = m[0]; t = re.search(r' text="([^"]*)"', n)[1]; d = re.search(r'content-desc="([^"]*)"', n)[1]
        if (text in (t, d)) if exact else (text in t or text in d):
            x0, y0, x1, y1 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups()); hits.append(((x0 + x1) // 2, (y0 + y1) // 2))
    return hits[nth] if len(hits) > abs(nth) - (nth < 0) else None
def wait(text, t=20, **k):
    end = time.time() + t
    while time.time() < end:
        p = find(text, **k)
        if p: return p
        time.sleep(.5)
    raise AssertionError('not on screen: ' + text)
def tap(text, **k): x, y = wait(text, **k); sh(f'input tap {x} {y}'); time.sleep(.7)
def down(): sh('input swipe 500 1600 500 700 250'); time.sleep(.8)
def until(f, what, t=60):
    end = time.time() + t
    while time.time() < end:
        try:
            if f(): return
        except KeyError: pass
        time.sleep(1)
    raise AssertionError('never happened: ' + what)
def ok(s): say('  ok ', s)
def old_database():
    """Days kept by the version before this one, to see that an update loses nothing."""
    f = OUT + '/old.db'; d = sqlite3.connect(f); far = str(dt.date.today() - dt.timedelta(20))
    for q in ('CREATE TABLE `Food` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `day` TEXT NOT NULL, `meal` TEXT NOT NULL, `name` TEXT NOT NULL, `qty` TEXT NOT NULL, `kcal` INTEGER NOT NULL, `protein` REAL NOT NULL, `carbs` REAL NOT NULL, `fat` REAL NOT NULL)', 'CREATE INDEX `index_Food_day` ON `Food` (`day`)',
              'CREATE TABLE `Known` (`key` TEXT NOT NULL, `text` TEXT NOT NULL, `items` TEXT NOT NULL, `used` INTEGER NOT NULL, PRIMARY KEY(`key`))',
              'CREATE TABLE `Day` (`day` TEXT NOT NULL, `water` INTEGER NOT NULL, `sleep` INTEGER NOT NULL, `steps` INTEGER NOT NULL, `ver` INTEGER NOT NULL, `sent` INTEGER NOT NULL, PRIMARY KEY(`day`))',
              'CREATE TABLE `Exercise` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `day` TEXT NOT NULL, `name` TEXT NOT NULL, `min` INTEGER NOT NULL, `kcal` INTEGER NOT NULL)', 'CREATE INDEX `index_Exercise_day` ON `Exercise` (`day`)',
              'CREATE TABLE `Walk` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `day` TEXT NOT NULL, `start` INTEGER NOT NULL, `seconds` INTEGER NOT NULL, `meters` REAL NOT NULL, `kcal` REAL NOT NULL, `done` INTEGER NOT NULL)', 'CREATE INDEX `index_Walk_day` ON `Walk` (`day`)',
              'CREATE TABLE `Point` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `walk` INTEGER NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL)', 'CREATE INDEX `index_Point_walk` ON `Point` (`walk`)',
              'CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)', "INSERT INTO room_master_table VALUES (42,'older')", 'PRAGMA user_version=1'): d.execute(q)
    d.execute('INSERT INTO Day VALUES (?,6,400,0,1,1)', [far]); d.execute("INSERT INTO Food VALUES (NULL,?,'রাত','পুরোনো খাবার','১ বাটি',333,1,1,1)", [far]); d.commit(); d.close()
    adb('root'); time.sleep(4); adb('wait-for-device'); adb('push', f, '/data/local/tmp/days.db'); home = '/data/data/com.caloriemate.daily'; os.remove(f)
    say(sh(f'O=$(stat -c %u {home}); mkdir -p {home}/databases && cp /data/local/tmp/days.db {home}/databases/days.db && chown -R $O:$O {home}/databases && restorecon -R {home}/databases; ls -lZ {home}/databases')); return far
def couple(today):
    """First as the one who invites, then as the one invited."""
    import cv2
    sh('settings put system font_scale 1.0'); sh('cmd uimode night no'); time.sleep(2)
    week = [str(dt.date.fromisoformat(today) - dt.timedelta(i)) for i in range(7)]
    tap('আমরা', exact=True, nth=-1); tap('সপ্তাহ', exact=True); wait('এই সপ্তাহ'); shot('20-week-alone'); tap('দিন', exact=True)
    tap('আপনার নাম'); sh('input text Ami'); sh('input keyevent 4'); time.sleep(1); tap('আমন্ত্রণ বানান'); wait('লিংক পাঠান'); time.sleep(1); shot('21-invite')
    link = cv2.QRCodeDetector().detectAndDecode(cv2.imread(OUT + '/21-invite.png'))[0]; assert link.startswith('http://localhost:8099/join/#CM2.'), link
    c = json.loads(base64.urlsafe_b64decode(link.split('#CM2.')[1] + '==')); key = base64.b64decode(c['k']); assert c['i'] == 'app-77aa' and c['o'] == ID and len(key) == 32; ok('the QR on the screen can be read by a camera')
    def theirs(day, o): shared['app-77aa', day] = {'day': day, 'rev': 1 + max([d['rev'] for d in shared.values()], default=0), **lock(key, 'duo|app-77aa|' + day, json.dumps({'name': 'প্রিয়া', 'v': 1, 'day': day, **o}))}
    for i, d in enumerate(week):
        if i != 3: theirs(d, {'water': 5 + i % 4, 'sleep': 400 + i * 20, 'steps': 3000 + i * 900, 'stepKcal': 100, 'food': [{'meal': 'দুপুর', 'name': 'ভাত ও ডাল', 'qty': '১ প্লেট', 'kcal': 1300 + i * 110}, {'meal': 'রাত', 'name': 'রুটি', 'qty': '৩টা', 'kcal': 360}], 'exercise': [{'name': 'যোগব্যায়াম', 'min': 25, 'kcal': 70}], 'walks': [{'start': '17:00', 'sec': 1200, 'm': 1500, 'kcal': 80}]})
    duo['joined'] = True; mates['app-77aa'] = 'theirs'
    wait('প্রিয়া', 40); wait('১৬৬০'); shot('22-day'); ok('the other one\'s day is on the screen')
    until(lambda: (ID, today) in shared, 'own day shared', 60); mine = json.loads(unlock(key, f'duo|{ID}|{today}', shared[ID, today])); assert mine['name'] == 'Ami' and sum(x['kcal'] for x in mine['food']) == 700 and 'kg' not in mine and 'lat' not in json.dumps(mine), mine; ok('own day goes to the other, sealed for the two')
    tap('সপ্তাহ', exact=True); wait('দিনে গড়ে'); shot('23-week'); down(); shot('24-week-charts'); down(); shot('25-week-more'); sh('cmd uimode night yes'); time.sleep(2); shot('26-week-dark'); sh('cmd uimode night no'); time.sleep(2)
    sh('input swipe 500 700 500 2000 150'); sh('input swipe 500 700 500 2000 150'); time.sleep(1)
    def they_say(t, age=0): i = os.urandom(12).hex(); msgs.append({'id': i, 'app': 'app-77aa', 'at': time.time() - age, 'seen': False, **lock(key, 'msg|app-77aa|' + i, t)}); return msgs[-1]
    they_say('কেমন আছ?'); tap('মেসেজ', exact=True); wait('কেমন আছ?'); until(lambda: msgs[0]['seen'], 'seen mark', 15)
    tap('মেসেজ লিখুন'); sh("input text 'bhalo%sachi'"); time.sleep(1); shot('27-typing'); tap('পাঠান', exact=True); until(lambda: len(msgs) == 2, 'sending', 15); assert unlock(key, f"msg|{ID}|{msgs[1]['id']}", msgs[1]) == 'bhalo achi'
    wait('দেখেননি'); msgs[1]['seen'] = True; wait('দেখেছেন'); sh('input keyevent 4'); time.sleep(1); shot('28-talk'); ok('messages go both ways')
    for m in msgs: m['at'] -= 290
    time.sleep(16); assert not find('কেমন আছ?') and not find('bhalo achi') and not find('দেখার আগেই'), 'message stayed'; ok('messages leave the screen after five minutes')
    tap('মেসেজ লিখুন'); sh('input text hello'); time.sleep(1); tap('পাঠান', exact=True); until(lambda: len(msgs) == 3, 'sending', 15); msgs[2]['at'] -= 290; wait('দেখার আগেই মুছে গেছে', 25); sh('input keyevent 4'); shot('29-lost'); ok('says when a message went unseen')
    tap('মেসেজ এলে জানান', exact=True); time.sleep(1); sh('input keyevent 3'); time.sleep(2); they_say('গোপন কথা'); there = lambda: 'নতুন মেসেজ এসেছে' in sh('dumpsys notification --noredact')
    until(there, 'message notification', 60); assert 'গোপন' not in sh('dumpsys notification --noredact'), 'the notification gives the message away'; assert not msgs[3]['seen']
    sh('cmd statusbar expand-notifications'); time.sleep(2); shot('30-note'); tap('নতুন মেসেজ এসেছে'); wait('গোপন কথা'); ok('a message in the background is announced without its words')
    tap('মেসেজ এলে জানান', exact=True); time.sleep(1); assert 'TalkService' not in sh('dumpsys activity services com.caloriemate.daily'), 'still listening'
    tap('সেটিংস', exact=True, nth=-1); down(); wait('আমরা দুজন'); shot('31-settings'); tap('সংযোগ কাটুন', nth=-1, exact=True); wait('দুজনের সংযোগ কাটবেন?'); tap('দুজনের সংযোগ কাটুন', exact=True); until(lambda: not duo, 'ending it', 20); tap('আমরা', exact=True, nth=-1); tap('দিন', exact=True); wait('আমন্ত্রণ বানান'); ok('ended by the one who invited')
    # The other phone: nothing on it, only the invitation
    sh('pm clear com.caloriemate.daily'); key = os.urandom(32); duo.update(owner=ID, mate='app-88bb', joined=False); mates['app-88bb'] = 'first-token'
    for d in week[:3]: shared[ID, d] = {'day': d, 'rev': len(shared) + 1, **lock(key, f'duo|{ID}|{d}', json.dumps({'name': 'অপু', 'water': 3, 'food': [{'meal': 'সকাল', 'name': 'পরোটা', 'qty': '২টা', 'kcal': 520}]}))}
    code = 'CM2.' + base64.urlsafe_b64encode(json.dumps({'u': 'http://localhost:8099', 'i': 'app-88bb', 't': 'first-token', 'k': base64.b64encode(key).decode(), 'o': ID}).encode()).decode().rstrip('=')
    sh(f"am start -W -a android.intent.action.VIEW -d 'caloriemate://join?c={code}'"); wait('দুজনে যুক্ত হবেন?'); tap('আপনার নাম'); sh('input text Tumi'); time.sleep(1); shot('32-join'); tap('যুক্ত হন', exact=True, nth=-1); wait('পরোটা', 40); shot('33-joined'); assert len(mates['app-88bb']) == 64; ok('the invited phone joins through the link')
    tap('খাবার', exact=True, nth=-1); tap('কী খেয়েছেন'); sh("input text 'bhat'"); time.sleep(1); tap('ক্যালরি হিসাব করুন'); wait('মোট ৩৫০ ক্যালরি'); assert asked[-1] == 'bhat'; tap('যোগ করুন', exact=True)
    until(lambda: ('app-88bb', today) in shared, 'their day', 90); x = json.loads(unlock(key, f'duo|app-88bb|{today}', shared['app-88bb', today])); assert x['name'] == 'Tumi' and sum(f['kcal'] for f in x['food']) == 350, x; ok('calories and days work without a khata of their own')
    mates.pop('app-88bb'); duo.clear(); tap('আমরা', exact=True, nth=-1); wait('আমন্ত্রণ পেয়েছেন?', 60); assert not find('পরোটা'); shot('34-cut'); ok('once ended, the other one\'s days are gone from the phone')
def main():
    say(adb('install', '-r', APK, t=180)); far20 = old_database(); adb('reverse', 'tcp:8099', 'tcp:8099'); sh('settings put secure location_mode 3')
    sh('settings put global auto_time 0'); noon = sh('date +%Y-%m-%d').strip() + 'T14:00:00'; sh(f"cmd alarm set-time {int(sh(f'date -d {noon} +%s').strip()) * 1000}"); say(sh('date').strip()) # the page looks different late in the evening
    code = 'CM1.' + base64.urlsafe_b64encode(json.dumps({'u': 'http://localhost:8099', 'i': ID, 't': TOKEN, 'k': base64.b64encode(KEY).decode()}).encode()).decode()
    sh('am start -W -n com.caloriemate.daily/com.caloriemate.ai.MainActivity'); wait('আগে আপনার ওজন দিন'); shot('1-first')
    tap('সেটিংস', exact=True, nth=-1); tap('ওজন, কেজি'); sh('input text 70'); tap('দিনে কত ক্যালরি'); sh('input text 2000'); sh('input keyevent 4'); time.sleep(1); tap('সেভ করুন'); ok('weight and goal')
    sh(f"am start -W -a android.intent.action.VIEW -d 'caloriemate://pair?c={code}'"); wait('খাতার সাথে যুক্ত করবেন?'); shot('2-pair'); tap('যুক্ত করুন', exact=True, nth=-1); wait('যুক্ত আছে', 40); shot('3-settings'); ok('paired through the link')
    until(lambda: days[far20]['sleep'] == 400 and days[far20]['food'][0]['kcal'] == 333, 'days of the older version', 60); ok('an update keeps the days of the older version')
    tap('খাবার', exact=True, nth=-1); tap('কী খেয়েছেন'); sh("input text '2%sruti%s1%sdim'"); sh('input keyevent 4'); time.sleep(1); tap('ক্যালরি হিসাব করুন'); wait('মোট ৩৫০ ক্যালরি'); shot('4-food'); assert asked == ['2 ruti 1 dim'], asked
    tap('যোগ করুন', exact=True); wait('৩৫০ ক্যালরি'); ok('food through the khata')
    tap('এক গ্লাস পানি'); tap('এক গ্লাস পানি'); down(); tap('আধা ঘণ্টা বাড়ান'); tap('আধা ঘণ্টা বাড়ান'); tap('ব্যায়াম যোগ'); tap('কত মিনিট'); sh('input text 20'); time.sleep(1); shot('5-sport'); tap('যোগ করুন', exact=True, nth=-1); down(); wait('২০ মিনিট'); shot('6-today')
    today = sh('date +%Y-%m-%d').strip(); until(lambda: days[today]['exercise'], 'sync', 90); d = days[today]; say(json.dumps(d, ensure_ascii=False))
    assert d['water'] == 2 and d['sleep'] == 450 and sum(f['kcal'] for f in d['food']) == 350 and d['exercise'][0]['kcal'] == 105 and d['goal'] == 2000; ok('the day arrived, encrypted')
    tap('খাবার', exact=True, nth=-1); tap('2 ruti 1 dim'); wait('আগেরবারের সেভ করা হিসাব'); assert len(asked) == 1; ok('known food needs no request')
    # GPS: about 1.4 m/s to the north-east, half of it with the screen off
    pos = [0]
    def fix(): m = pos[0] * 2.8; adb('emu', 'geo', 'fix', f'{90.4 + m * .6 / 102400:.7f}', f'{23.7 + m * .8 / 111195:.7f}')
    fix(); tap('হাঁটা', exact=True, nth=-1); tap('হাঁটা শুরু'); time.sleep(2)
    for t in ('While using the app', 'Only this time'):
        if find(t): shot('7-permission'); tap(t); break
    wait('হাঁটা শেষ'); began = time.time()
    def steps(n):
        for _ in range(n): t0 = time.time(); fix(); pos[0] += 1; time.sleep(max(0, 2 - (time.time() - t0)))
    steps(15); wait('ক্যালরি'); shot('8-walking'); sh('input keyevent 223'); time.sleep(1); say('screen', re.search(r'mWakefulness=\w+', sh('dumpsys power'))[0]); steps(30); sh('input keyevent 224'); sh('wm dismiss-keyguard'); time.sleep(2); shot('9-after'); say('walked for', round(time.time() - began), 's')
    tap('হাঁটা শেষ'); wait('আগের হাঁটা'); shot('10-walked'); until(lambda: days[today]['walks'], 'walk sync', 90); w = days[today]['walks'][0]; say(w)
    assert 105 <= w['m'] <= 135 and w['kcal'] >= 4 and 'lat' not in json.dumps(days), w; ok('walk measured with the screen off; route stays on the phone')
    tap('সেটিংস', exact=True, nth=-1); down()
    if find('সারাদিনের কদম গুনুন'):
        tap('সারাদিনের কদম গুনুন'); time.sleep(1)
        if find('Allow', exact=True): tap('Allow', exact=True)
        time.sleep(2); s = sh('dumpsys activity services com.caloriemate.daily'); assert 'StepService' in s and 'isForeground=true' in s, s[:800]; ok('all-day step counter runs')
    else: say('  --  this emulator has no step sensor')
    # The nightly question: half a minute before 23:30, then opened after midnight, still about the day that asked
    adb('root'); time.sleep(4); adb('wait-for-device'); adb('reverse', 'tcp:8099', 'tcp:8099'); sh('settings put global auto_time 0')
    def clock(day, hms): ms = int(sh(f"date -d '{day}T{hms}' +%s").strip()) * 1000; say('set clock', sh(f'cmd alarm set-time {ms}').strip(), sh('date').strip())
    clock(today, '23:29:30'); note = lambda: re.search(r'আজকের হিসাবে বাকি আছে', sh('dumpsys notification --noredact')) is not None
    time.sleep(8); assert not note(), 'asked too early'
    until(note, 'the 23:30 notification', 90); say(sh('date').strip()); x = re.search(r'android.text=.*?\((.*?)\)\n', sh("dumpsys notification --noredact | grep -A60 'channel=remind'")); say(x and x[1]); ok('asks at 23:30')
    morrow = str(dt.date.fromisoformat(today) + dt.timedelta(1)); clock(morrow, '00:05:00')
    sh('cmd statusbar expand-notifications'); time.sleep(2); shot('13-note'); tap('আজকের হিসাবে বাকি আছে'); wait('গতকাল'); wait('এখনো বাকি'); shot('14-missed'); ok('opens the day that asked, also after midnight')
    had = {f['meal'] for f in days[today]['food']}; lack = next(m for m in ('সকাল', 'দুপুর', 'রাত') if m not in had); name = {'সকাল': 'সকালের', 'দুপুর': 'দুপুরের', 'রাত': 'রাতের'}[lack]
    tap(name + ' খাবার লিখুন'); wait('-এর হিসাবে যাবে'); shot('15-food-missed'); tap('2 ruti 1 dim'); tap('যোগ করুন', exact=True); wait('৭০০ ক্যালরি')
    until(lambda: {f['meal'] for f in days[today]['food']} == had | {lack}, 'missed meal sync', 90); assert morrow not in days or not days[morrow]['food']; ok('missed meal went to its own day')
    # Any day through the calendar
    far = dt.date.fromisoformat(today) - dt.timedelta(1); tap('তারিখ বাছুন'); time.sleep(1); shot('16-calendar')
    if far.month != dt.date.fromisoformat(today).month: tap('Change to previous month'); time.sleep(1)
    tap(f'{far:%B} {far.day}, {far.year}'); tap('এই দিন', exact=True); wait('২ দিন আগে'); down(); tap('আধা ঘণ্টা বাড়ান'); until(lambda: days[str(far)]['sleep'] == 420, 'old day sync', 90); ok('sleep of an earlier day through the calendar')
    tap('সেটিংস', exact=True, nth=-1); down(); down(); wait('রাতে মনে করান'); shot('17-remind'); tap('রাতে মনে করান', exact=True); time.sleep(1); assert 'Reminder' not in sh("dumpsys alarm | grep -A3 'RTC_WAKEUP.*com.caloriemate.daily'"), 'alarm stayed'; tap('রাতে মনে করান', exact=True); time.sleep(1)
    assert 'com.caloriemate.ai.Reminder' in sh('dumpsys alarm'); tap('আজ', exact=True, nth=-1); wait('আজ', exact=True); ok('the question can be switched off and on')
    clock(today, '20:00:00'); time.sleep(1)
    sh('cmd uimode night yes'); time.sleep(2); tap('আজ', exact=True, nth=-1); shot('11-dark'); sh('settings put system font_scale 1.3'); time.sleep(2); shot('12-large')
    sh('am force-stop com.caloriemate.daily'); sh('am start -W -n com.caloriemate.daily/com.caloriemate.ai.MainActivity'); wait('৭০০ ক্যালরি'); ok('everything still there after a restart')
    couple(today)
    crash = adb('logcat', '-d', '-b', 'crash'); assert 'com.caloriemate' not in crash, crash[-3000:]; say('ALL PASSED')
try: main()
except BaseException as e:
    say('FAILED', traceback.format_exc()[-1500:]); shot('failed'); open(OUT + '/screen.xml', 'w').write(dump()); open(OUT + '/logcat.txt', 'w').write(adb('logcat', '-d', '-t', '1500')); sys.exit(1)
