#!/usr/bin/env python3
"""Builds the Global Numbers catalog (Kotlin) + doc table from carrier data fetched on 24 Nov 2026 (UTC+8).
Inputs (fetched read-only, no accounts): Twilio SiteNumbersPricing.csv, Plivo per-country pricing pages (only pages that
render a country-specific table count as verified), Telnyx 'International Numbers - Required Documents' table, DIDWW
regulatory-requirements table. Telnyx + DIDWW publish no per-country monthly price we could read -> UNCONFIRMED."""
import csv, json, sys

TW = {}
for r in csv.DictReader(open('/tmp/tw-numbers.csv')):
    if r['Voice Enabled'] != 'Yes' or r['Phone Number Type'] == 'Toll Free' or r['Country'] == 'Jersey': continue
    TW.setdefault(r['ISO'], []).append((r['Phone Number Type'], float(r['Phone Number Price / month']), r['Address Required'] == 'Yes'))
# Twilio per-country pages read the same day that differ from / add to the CSV
TW_PAGE = {'GB': ('Local', 3.50), 'ID': ('Local', 24.15)}
PLIVO = {'US': ('Local', 0.50), 'CA': ('Local', 0.75), 'GB': ('Local', 0.85), 'AE': ('Local', 150.00), 'SG': ('Local', 5.00), 'MY': ('Local', 4.00),
         'ID': ('Local', 20.00), 'AU': ('Local', 2.50), 'NZ': ('Local', 2.55), 'BR': ('Local', 5.00)}  # IN: INR 200, India-registered only
TELNYX = {'US': ('Local', 1.00)}  # telnyx.com/pricing/numbers: 'Telnyx $1.00 US local / mo'; other countries not published
cov = json.load(open('/tmp/cov.json')); TX, DW = cov['tx'], cov['dw']

# iso, name, dial, region, telnyx/didww name, cities, aliases
C = [
 ('US','United States','+1','North America','United States',[('212','New York'),('310','Los Angeles'),('415','San Francisco'),('312','Chicago'),('305','Miami'),('512','Austin'),('206','Seattle'),('808','Honolulu')],['USA','America']),
 ('CA','Canada','+1','North America','Canada',[('416','Toronto'),('604','Vancouver'),('514','Montréal'),('403','Calgary'),('613','Ottawa')],[]),
 ('PR','Puerto Rico','+1','North America','Puerto Rico',[('787','San Juan'),('939','Island-wide (overlay)')],[]),
 ('GB','United Kingdom','+44','Europe','United Kingdom',[('20','London'),('161','Manchester'),('121','Birmingham'),('131','Edinburgh'),('141','Glasgow')],['UK','Britain','England']),
 ('IE','Ireland','+353','Europe','Ireland',[('1','Dublin'),('21','Cork'),('91','Galway'),('61','Limerick')],['Eire']),
 ('DE','Germany','+49','Europe','Germany',[('30','Berlin'),('40','Hamburg'),('89','Munich'),('69','Frankfurt'),('221','Cologne')],['Deutschland']),
 ('FR','France','+33','Europe','France',[('1','Paris / Île-de-France'),('2','North-west'),('3','North-east'),('4','South-east (Lyon, Marseille)'),('5','South-west (Bordeaux)')],[]),
 ('NL','Netherlands','+31','Europe','Netherlands',[('20','Amsterdam'),('10','Rotterdam'),('70','The Hague'),('30','Utrecht')],['Holland']),
 ('BE','Belgium','+32','Europe','Belgium',[('2','Brussels'),('3','Antwerp'),('9','Ghent'),('4','Liège')],[]),
 ('LU','Luxembourg','+352','Europe','Luxembourg',[('','Nationwide (no area codes)')],[]),
 ('CH','Switzerland','+41','Europe','Switzerland',[('44','Zürich'),('22','Geneva'),('61','Basel'),('31','Bern'),('21','Lausanne')],[]),
 ('AT','Austria','+43','Europe','Austria',[('1','Vienna'),('316','Graz'),('662','Salzburg'),('512','Innsbruck')],[]),
 ('IT','Italy','+39','Europe','Italy',[('02','Milan'),('06','Rome'),('011','Turin'),('081','Naples')],['Italia']),
 ('ES','Spain','+34','Europe','Spain',[('91','Madrid'),('93','Barcelona'),('96','Valencia'),('954','Seville')],['España']),
 ('PT','Portugal','+351','Europe','Portugal',[('21','Lisbon'),('22','Porto'),('239','Coimbra')],[]),
 ('SE','Sweden','+46','Europe','Sweden',[('8','Stockholm'),('31','Gothenburg'),('40','Malmö')],[]),
 ('NO','Norway','+47','Europe','Norway',[('','Nationwide (no area codes)')],[]),
 ('DK','Denmark','+45','Europe','Denmark',[('','Nationwide (no area codes)')],[]),
 ('FI','Finland','+358','Europe','Finland',[('9','Helsinki'),('2','Turku'),('3','Tampere')],[]),
 ('PL','Poland','+48','Europe','Poland',[('22','Warsaw'),('12','Kraków'),('71','Wrocław'),('58','Gdańsk')],['Polska']),
 ('CZ','Czech Republic','+420','Europe','Czech Republic',[('2','Prague'),('5','Brno')],['Czechia']),
 ('SK','Slovakia','+421','Europe','Slovakia',[('2','Bratislava'),('55','Košice')],[]),
 ('HU','Hungary','+36','Europe','Hungary',[('1','Budapest'),('52','Debrecen')],[]),
 ('RO','Romania','+40','Europe','Romania',[('21','Bucharest'),('264','Cluj-Napoca'),('256','Timișoara')],[]),
 ('BG','Bulgaria','+359','Europe','Bulgaria',[('2','Sofia'),('52','Varna'),('32','Plovdiv')],[]),
 ('GR','Greece','+30','Europe','Greece',[('21','Athens'),('231','Thessaloniki')],[]),
 ('HR','Croatia','+385','Europe','Croatia',[('1','Zagreb'),('21','Split')],[]),
 ('EE','Estonia','+372','Europe','Estonia',[('','Nationwide (no area codes)')],[]),
 ('LT','Lithuania','+370','Europe','Lithuania',[('5','Vilnius'),('37','Kaunas')],[]),
 ('CY','Cyprus','+357','Europe','Cyprus',[('22','Nicosia'),('25','Limassol')],[]),
 ('UA','Ukraine','+380','Europe','Ukraine',[('44','Kyiv'),('32','Lviv'),('48','Odesa')],[]),
 ('AU','Australia','+61','Asia-Pacific','Australia',[('2','Sydney / NSW / ACT'),('3','Melbourne / VIC / TAS'),('7','Brisbane / QLD'),('8','Perth / Adelaide / NT')],[]),
 ('NZ','New Zealand','+64','Asia-Pacific','New Zealand',[('9','Auckland'),('4','Wellington'),('3','Christchurch')],[]),
 ('JP','Japan','+81','Asia-Pacific','Japan',[('50','National IP number (050)'),('3','Tokyo'),('6','Osaka'),('52','Nagoya'),('45','Yokohama')],['Nippon']),
 ('SG','Singapore','+65','Asia-Pacific','Singapore',[('6','Island-wide (fixed line)')],[]),
 ('MY','Malaysia','+60','Asia-Pacific','Malaysia',[('3','Kuala Lumpur'),('4','Penang'),('7','Johor Bahru')],[]),
 ('TH','Thailand','+66','Asia-Pacific','Thailand',[('2','Bangkok'),('53','Chiang Mai')],[]),
 ('PH','Philippines','+63','Asia-Pacific','Philippines',[('2','Manila'),('32','Cebu')],[]),
 ('VN','Vietnam','+84','Asia-Pacific','Vietnam',[('24','Hanoi'),('28','Ho Chi Minh City')],['Viet Nam']),
 ('HK','Hong Kong','+852','Asia-Pacific','Hong Kong',[('','Nationwide (no area codes)')],[]),
 ('KR','South Korea','+82','Asia-Pacific','South Korea',[('2','Seoul'),('51','Busan')],['Korea']),
 ('TW','Taiwan','+886','Asia-Pacific','Taiwan',[('2','Taipei'),('7','Kaohsiung')],[]),
 ('ID','Indonesia','+62','Asia-Pacific','Indonesia',[('21','Jakarta'),('31','Surabaya'),('22','Bandung'),('61','Medan'),('24','Semarang')],[]),
 ('CN','China','+86','Asia-Pacific','China',[('10','Beijing'),('21','Shanghai'),('20','Guangzhou'),('755','Shenzhen')],['PRC']),
 ('IN','India','+91','South Asia','India',[('22','Mumbai'),('11','Delhi'),('80','Bengaluru'),('40','Hyderabad'),('44','Chennai'),('33','Kolkata')],['Bharat']),
 ('PK','Pakistan','+92','South Asia','Pakistan',[('21','Karachi'),('42','Lahore'),('51','Islamabad')],[]),
 ('BD','Bangladesh','+880','South Asia','Bangladesh',[('2','Dhaka'),('31','Chattogram')],[]),
 ('LK','Sri Lanka','+94','South Asia','Sri Lanka',[('11','Colombo'),('81','Kandy')],[]),
 ('MX','Mexico','+52','Latin America','Mexico',[('55','Mexico City'),('33','Guadalajara'),('81','Monterrey'),('664','Tijuana')],['México']),
 ('BR','Brazil','+55','Latin America','Brazil',[('11','São Paulo'),('21','Rio de Janeiro'),('61','Brasília'),('31','Belo Horizonte')],['Brasil']),
 ('AR','Argentina','+54','Latin America','Argentina',[('11','Buenos Aires'),('351','Córdoba')],[]),
 ('CL','Chile','+56','Latin America','Chile',[('2','Santiago'),('32','Valparaíso')],[]),
 ('CO','Colombia','+57','Latin America','Colombia',[('601','Bogotá'),('604','Medellín'),('602','Cali')],[]),
 ('PE','Peru','+51','Latin America','Peru',[('1','Lima'),('54','Arequipa')],['Perú']),
 ('PA','Panama','+507','Latin America','Panama',[('','Nationwide (no area codes)')],['Panamá']),
 ('CR','Costa Rica','+506','Latin America','Costa Rica',[('','Nationwide (no area codes)')],[]),
 ('EC','Ecuador','+593','Latin America','Ecuador',[('2','Quito'),('4','Guayaquil')],[]),
 ('AE','United Arab Emirates','+971','Middle East','United Arab Emirates',[('4','Dubai'),('2','Abu Dhabi'),('6','Sharjah')],['UAE','Emirates','Dubai']),
 ('IL','Israel','+972','Middle East','Israel',[('3','Tel Aviv'),('2','Jerusalem'),('4','Haifa')],[]),
 ('SA','Saudi Arabia','+966','Middle East','Saudi Arabia',[('11','Riyadh'),('12','Jeddah')],['KSA']),
 ('TR','Turkey','+90','Middle East','Turkey',[('212','Istanbul (Europe)'),('216','Istanbul (Asia)'),('312','Ankara')],['Türkiye']),
 ('ZA','South Africa','+27','Africa','South Africa',[('11','Johannesburg'),('21','Cape Town'),('31','Durban')],['RSA']),
 ('NG','Nigeria','+234','Africa','Nigeria',[('1','Lagos'),('9','Abuja')],[]),
 ('KE','Kenya','+254','Africa','Kenya',[('20','Nairobi'),('41','Mombasa')],[]),
 ('GH','Ghana','+233','Africa','Ghana',[('30','Accra')],[]),
 ('EG','Egypt','+20','Africa','Egypt',[('2','Cairo'),('3','Alexandria')],[]),
 ('MA','Morocco','+212','Africa','Morocco',[('522','Casablanca'),('537','Rabat')],[]),
 ('UG','Uganda','+256','Africa','Uganda',[('414','Kampala')],[]),
]
OVERRIDE = {
 'IN': ('RESTRICTED', 'Indian-registered business (GST/CoI) + KYC required; Telnyx: 4 districts, 12-month term; Twilio: no local numbers. Domestic VoIP-to-phone calls are banned.'),
 'ID': ('RESTRICTED', 'Needs an Indonesian business (NIB) or local ID + NPWP tax ID, and an Indonesian address.'),
 'AE': ('LIMITED', 'Twilio, Telnyx and DIDWW offer no local UAE numbers; Plivo lists local at $150/mo (requirements unconfirmed).'),
 'CN': ('LIMITED', 'DIDWW: shared-cost/UIFN only; Twilio does not carry voice to/from mainland China; Telnyx: case-by-case.'),
}
def offered(v): return v not in (None, '', '-', 'N/A', 'Numbers not available')
def has(codes, *ns):
    import re
    nums = set(re.findall(r'\b(\d+)\b', codes.split('(')[0])); letters = set(re.findall(r'\b([a-z]{1,2})\b', codes[codes.find('('):] if '(' in codes else ''))
    return any(n in nums for n in ns), letters

rows = []
for iso, name, dial, region, key, cities, aliases in C:
    tx = TX.get(key) or TX.get(key.replace(' and ', ' And ')) or {}; dw = DW.get(key) or {}
    tx_types = [t for t in ('local', 'national', 'mobile') if offered(tx.get(t))]
    dw_types = [t for t in ('local', 'national', 'mobile') if offered(dw.get(t))]
    prices = []  # (usd, carrier, type)
    for typ, p, _ in TW.get(iso, []): prices.append((p, 'Twilio', typ))
    if iso in TW_PAGE: prices = [x for x in prices if x[1] != 'Twilio' or x[2] != TW_PAGE[iso][0]] + [(TW_PAGE[iso][1], 'Twilio', TW_PAGE[iso][0])]
    if iso in PLIVO: prices.append((PLIVO[iso][1], 'Plivo', PLIVO[iso][0]))
    if iso in TELNYX: prices.append((TELNYX[iso][1], 'Telnyx', TELNYX[iso][0]))
    prices.sort()
    carriers = sorted(set([c for _, c, _ in prices] + (['Telnyx'] if tx_types else []) + (['DIDWW'] if dw_types else [])))
    if iso in OVERRIDE: av, note = OVERRIDE[iso]
    elif not carriers:
        tf = offered(dw.get('tollfree')) or offered(tx.get('tollfree'))
        av, note = 'LIMITED', ('Only toll-free numbers are listed (no local voice numbers) by these carriers.' if tf else 'None of Telnyx, DIDWW, Twilio or Plivo lists a voice number here today.')
    else:
        codes = ' '.join(tx.get(t, '') for t in tx_types[:1])
        local_addr, letters = has(codes, '4', '5', '6') if codes else (False, set())
        entity, _ = has(codes, '20', '21') if codes else (False, set())
        tw_addr = any(a for _, _, a in TW.get(iso, []))
        no_docs = (tx.get('local') == 'Not required') or (not tx_types and dw.get('local') == 'Registration not required' and not tw_addr)
        if entity: av, note = 'RESTRICTED', 'Telnyx asks for an in-country trade licence / local entity.'
        elif local_addr or 'b' in letters: av, note = 'LOCAL_ADDRESS', 'Local address (often in the same city) and ID required.'
        elif no_docs: av, note = 'AVAILABLE', 'No documents needed for local numbers.'
        else: av, note = 'AVAILABLE_KYC', 'End-user name, ID and address (any country) required.'
    tier = {'AVAILABLE': 1, 'AVAILABLE_KYC': 1, 'LOCAL_ADDRESS': 2}.get(av, 3)
    cheapest = prices[0] if prices else None
    runner = next((p for p in prices[1:] if p[1] != cheapest[1]), None) if cheapest else None
    rows.append(dict(iso=iso, name=name, dial=dial, region=region, cities=cities, aliases=aliases, av=av, note=note, tier=tier,
                     cheapest=cheapest, runner=runner, prices=prices, carriers=carriers, tx=tx_types, dw=dw_types))

def kstr(s): return '"' + s.replace('\\', '\\\\').replace('"', '\\"').replace('$', '\\$') + '"'
out = []
for r in rows:
    ch = r['cheapest']
    cents = int(round(ch[0] * 100)) if ch else None
    src = f"{ch[1]} {ch[2].lower()}" if ch else "UNCONFIRMED"
    if r["iso"] == "IN": src = "Plivo INR 200/mo, India-registered businesses only"
    cities = ', '.join(f"CityCode({kstr(a)}, {kstr(b)})" for a, b in r['cities'])
    carriers = ', '.join(kstr(c) for c in (sorted(set(r['carriers']) | {'Plivo'}) if r['iso'] == 'IN' else r['carriers']))
    # Customer catalog: never emit wholesale cents or carrier cost strings (those stay in the markdown doc only).
    out.append(f"        CountryCoverage({kstr(r['iso'])}, {kstr(r['name'])}, {kstr(r['dial'])}, {kstr(r['region'])}, {r['tier']}, Availability.{r['av']},\n"
               f"            listOf({cities}),\n            {kstr(r['note'])}, listOf({', '.join(kstr(a) for a in r['aliases'])}), listOf({carriers})),")
open('/tmp/catalog.kt.txt', 'w').write('\n'.join(out))

md = ['| Tier | Country | Status | Cheapest verified wholesale (carrier, type) | Next verified | Saving vs next | Other carriers offering numbers (price UNCONFIRMED) |', '|---|---|---|---|---|---|---|']
for r in sorted(rows, key=lambda r: (r['region'], r['name'])):
    ch, ru = r['cheapest'], r['runner']
    c = f"${ch[0]:.2f}/mo ({ch[1]}, {ch[2].lower()})" if ch else 'UNCONFIRMED'
    n = f"${ru[0]:.2f} ({ru[1]})" if ru else '—'
    s = f"${ru[0]-ch[0]:.2f}/mo ({(ru[0]-ch[0])/ru[0]*100:.0f}%)" if ru else '—'
    others = ', '.join(x for x in r['carriers'] if not any(x == p[1] for p in r['prices'])) or '—'
    label = {'AVAILABLE':'Available','AVAILABLE_KYC':'Available (KYC)','LOCAL_ADDRESS':'Local Address Required','RESTRICTED':'Restricted — Local Entity Required','LIMITED':'Limited — Quote only'}[r['av']]
    md.append(f"| {r['tier']} | {r['name']} {r['dial']} | {label} | {c} | {n} | {s} | {others} |")
open('/tmp/catalog.md', 'w').write('\n'.join(md))
print(len(rows), 'countries;', sum(1 for r in rows if r['cheapest']), 'with a verified price')
for r in rows:
    if not (r['tx'] or r['dw']) and r['iso'] not in TW and r['iso'] not in PLIVO: print('no carrier data:', r['iso'])
