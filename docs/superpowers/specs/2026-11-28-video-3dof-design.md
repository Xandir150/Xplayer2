# Video oynatıcıda 3DoF (uzayda sabit ekran) — tasarım notu

Durum: uygulandı ve XREAL Air 2 Pro + Xiaomi 18 Pro (Android 17) üzerinde 2D ve 3D SBS 60 Hz
modlarında gözlükte doğrulandı. Aşağıdaki "Doğrulanmayanlar" bölümü hariç.

## Amaç
XREAL gözlükle, Beam olmadan, herhangi bir Android telefonda video ekranının uzayda sabit
durması (baş dönünce ekran yerinde kalır). Kişisel kullanım için, Play sürümünün yanına
kurulabilen bir APK.

## Hedef dışı
- XREAL SDK entegrasyonu (yalnızca Unity; Beam Pro / Samsung S24+ ile sınırlı).
- 6DoF, XREAL dışı gözlüklerde baş takibi.
- PC Link davranışında değişiklik.

## Yaklaşımlar
1. **Seçilen — mevcut `OuToSbsGlView` çizimine dünya dönüşümü eklemek.** Her göz için çizilen
   dörtgen, bugünkü `glViewport` dikdörtgeniyle aynı açısal yeri kaplayan bir dünya düzlemine
   taşınır ve baş dönüşünün tersinden görülür. Baş verisi yokken dönüşüm birimdir; görüntü
   eskisiyle birebir aynıdır. SBS, OU, Lazy 3D, göz değiştirme, dikey kaydırma ve en-boy modları
   hiç değişmeden çalışır.
2. `VirtualDesktopGlView`'i video için kullanmak: OU dönüşümü, Lazy 3D derinlik çarpıtması ve
   en-boy modları yok; hepsini yeniden yazmak gerekirdi.
3. XREAL SDK (Unity): uygulamayı baştan yazmak ve telefon desteğini daraltmak demek.

## Parçalar
- **`HeadLockMath`** (saf Kotlin, JVM testli): göz dikdörtgeni → model matrisi, görüş·izdüşüm,
  yumuşak takip adımı, boyut adımları, kavis, yarım-SBS piksel oranı. `VirtualDesktopMath`'in
  görüş ve izdüşüm matrislerini yeniden kullanır. Göz başına yatay FOV 40°.
- **`OuToSbsGlView`**: köşe gölgelendiricisi `uModel` → isteğe bağlı kavis → `uMvp` sırasıyla
  çalışır; düz çizimde hepsi birimdir. Görüntü 48 dikey şeritli bir ağ olarak çizilir (kavis
  için). Her göz kendi yarısına `glScissor` ile kırpılır. Baş verisi akarken vsync'te yeniden
  çizim yapılır ve ekranın paneldeki konumu ana iş parçacığına bildirilir.
- **`ExternalPlayerPresentation`**: kontroller ve altyazılar (`PlayerView`) bildirilen konuma
  göre kaydırma + dönme + ölçekle ekranı izler.
- **`PlayerActivity`**: tercihler (`head_lock` dosyası), sensörü yalnızca gerekince açma, iki
  saniyede bir "hâlâ gerekli" yoklaması, gözlük penceresi reddedilince yeniden deneme.
- **`GlassesController`**: sensör sahipliği ("menu" ve "player" ayrı ister/bırakır), bağlantı
  sonradan kurulursa isteği hatırlama.
- **`DisplayUtils.pickExternal`**: kapalı ekranları atlar, 32:9 paneli tercih eder, yoksa en
  büyük açık ekranı seçer.
- **`RemoteControlActivity`**: mod düğmesi (3DoF kapalı / Sabit / Takip), Ortala, boyut − / +,
  Yatarak izle, Kavisli. Dokunmatik yüzeyde uzun basış da ortalar.

## Davranış kararları (benim seçimlerim)
- Varsayılan mod **Takip**: ekran başı kritik sönümlü bir yay gibi izler (yetişme ≈ 0,9 s,
  merkezde ±2° ölü bölge). Jiroskop kayması böylece kendiliğinden düzelir.
- Varsayılan boyut %85; adım %10; aralık %40–%250.
- Kavis: silindirin ekseni izleyiciden geçer (yarıçap = ekran uzaklığı); yay uzunluğu korunur.
- Eğilme kilidi kapalıyken ekran odanın ufkunu korur; açıkken başla birlikte yatar.
- Derleme: `debug` için `applicationIdSuffix ".dof"`, `playDebug` (VITURE SDK gerektirmez).
- "Glasses mode" listesine yarım-SBS (1920×1080, 60 Hz) eklendi; 3840 genişliğini veremeyen
  cihazlar için.

## Sahada bulunanlar
- **Gözlüğe geçiş reddi (Android 17):** Ana menünün gözlükteki sunum penceresi kapanmadan
  oynatıcınınki "display can not be found" ile reddediliyor. 250 ms arayla en çok 12 deneme;
  kayıtlarda dördüncü–beşinci denemede kabul edildiği görüldü.
- **Arka ekranlı telefon:** Kapalı ikinci dahili ekran aday listesinde yer alıyor; seçilmemeli.
- **Sensörün durması:** Başka bir video açılırken akış durup yeniden istenmeyebiliyor; yoklama
  bunu kapatıyor. Tetikleyen çağrı kesin olarak gösterilemedi; `GlassesController` sahiplik
  değişimlerini kayda yazıyor.
- **3D SBS 90 Hz** bu telefonda çalışmıyor (telefon gözlüğün kimliğini okuyamıyor, ekran
  kararıyor); **60 Hz** çalışıyor.

## Bilinen sınırlar
- Sağa-sola dönüş yalnızca jiroskoptan gelir ve kayar; Takip modu ve "Ortala" bunun içindir.
- Kontroller ve altyazılar kavisli ekranda bükülmez; düz kalır.
- Kumandanın başlığı ve süresi, dışarıdan yeni video açılınca eski videoda kalıyor.

## Doğrulanmayanlar
- Yarım-SBS modu ve "2D→3D" (Lazy 3D) ile sabit ekran gözlükte denenmedi.
- Eğilme kilidi ve kavisli ekranın gözlükteki görünümü (bu not yazılırken).
- XREAL Air 2 Pro dışındaki gözlükler ve başka telefonlar.
