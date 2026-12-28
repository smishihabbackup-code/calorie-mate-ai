"""Uses the app on an emulated phone the way its owner would, against a stand-in khata."""
import base64, http.server, json, re, subprocess, sys, threading, time, traceback
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
APK, OUT = sys.argv[1], sys.argv[2]
KEY = bytes(range(32)); TOKEN = 'test-token'; ID = 'app-test01'; days = {}; asked = []; log = open(OUT + '/phone.log', 'w')
def say(*a): print(*a, flush=True); print(*a, file=log, flush=True)
class Fake(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers['Content-Length']))); a = self.path.split('a=')[1]; code, r = 200, {'ok': True}
        if b.get('token') != TOKEN or b.get('app') != ID or self.headers['X-LifeOS'] != '1': code, r = 401, {'error': 'app_unknown'}
        elif a == 'app_food': asked.append(b['text']); r = {'items': [{'name': 'রুটি', 'qty': '২টা', 'kcal': 240, 'protein': 7.5, 'carbs': 46, 'fat': 3}, {'name': 'ডিম ভাজি', 'qty': '১টা', 'kcal': 110, 'protein': 6.5, 'carbs': 1, 'fat': 9}]}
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
def main():
    say(adb('install', '-r', APK, t=180)); adb('reverse', 'tcp:8099', 'tcp:8099'); sh('settings put secure location_mode 3')
    code = 'CM1.' + base64.urlsafe_b64encode(json.dumps({'u': 'http://localhost:8099', 'i': ID, 't': TOKEN, 'k': base64.b64encode(KEY).decode()}).encode()).decode()
    sh('am start -W -n com.caloriemate.daily/com.caloriemate.ai.MainActivity'); wait('আগে আপনার ওজন দিন'); shot('1-first')
    tap('সেটিংস', exact=True, nth=-1); tap('ওজন, কেজি'); sh('input text 70'); tap('দিনে কত ক্যালরি'); sh('input text 2000'); sh('input keyevent 4'); time.sleep(1); tap('সেভ করুন'); ok('weight and goal')
    sh(f"am start -W -a android.intent.action.VIEW -d 'caloriemate://pair?c={code}'"); wait('খাতার সাথে যুক্ত করবেন?'); shot('2-pair'); tap('যুক্ত করুন', exact=True, nth=-1); wait('যুক্ত আছে', 40); shot('3-settings'); ok('paired through the link')
    tap('খাবার', exact=True, nth=-1); tap('কী খেয়েছেন'); sh("input text '2%sruti%s1%sdim'"); sh('input keyevent 4'); time.sleep(1); tap('ক্যালরি হিসাব করুন'); wait('মোট ৩৫০ ক্যালরি'); shot('4-food'); assert asked == ['2 ruti 1 dim'], asked
    tap('যোগ করুন', exact=True); wait('৩৫০ ক্যালরি'); ok('food through the khata')
    tap('এক গ্লাস পানি'); tap('এক গ্লাস পানি'); down(); tap('আধা ঘণ্টা বাড়ান'); tap('আধা ঘণ্টা বাড়ান'); tap('ব্যায়াম যোগ'); tap('কত মিনিট'); sh('input text 20'); time.sleep(1); shot('5-sport'); tap('যোগ করুন', exact=True, nth=-1); wait('২০ মিনিট'); shot('6-today')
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
    import datetime as dt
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
    crash = adb('logcat', '-d', '-b', 'crash'); assert 'com.caloriemate' not in crash, crash[-3000:]; say('ALL PASSED')
try: main()
except BaseException as e:
    say('FAILED', traceback.format_exc()[-1500:]); shot('failed'); open(OUT + '/screen.xml', 'w').write(dump()); open(OUT + '/logcat.txt', 'w').write(adb('logcat', '-d', '-t', '1500')); sys.exit(1)
