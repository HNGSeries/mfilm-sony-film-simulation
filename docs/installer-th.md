# โปรแกรมลง M-Film Sony (คลิกเดียว)

โปรแกรมพกพา ไม่ต้องติดตั้ง เปิดแล้วเสียบกล้อง มันจะลง M-Film ให้เอง มีแอปเวอร์ชันล่าสุดอยู่ในตัวแล้ว

| เครื่อง | ไฟล์ |
|---|---|
| Windows 10/11 | `MFilm-Sony-Installer-Windows.exe` |
| Mac ชิป M1/M2/M3/M4 | `MFilm-Sony-Installer-Mac-Apple-Silicon.zip` |
| Mac ชิป Intel | `MFilm-Sony-Installer-Mac-Intel.zip` |

## กล้องที่ใช้ได้

โปรแกรมเดียวใช้ได้ทุกรุ่น ไม่ต้องโหลดแยกตามรุ่นกล้อง เสียบกล้องแล้วโปรแกรมจะบอกว่าเป็นรุ่นไหน

| กล้อง | โปรแกรมขึ้นว่า |
|---|---|
| a5000, a5100, a6000, a6300, a6500, a7 II, RX100 IV, NEX-5R, HX90V | `Sony a5000 found.` (ทดสอบบนกล้องจริงแล้ว) |
| a7, a7R, a7S, a7R II, a7S II, RX100 III และ V, RX10 II-III, RX1R II, NEX-5T/6, HX60/HX90/HX400/WX500 | `Sony a7 found. Made for this camera, not yet tested on one...` ลงต่อเลย ลงเสร็จช่วยส่ง `MFILM\MFILM.LOG` กลับมา |
| รุ่นอื่นที่ลงแอปได้ เช่น QX1 | หยุดรอ และขึ้นปุ่ม **"Install anyway"** เพราะ M-Film ไม่ได้ทำสำหรับรุ่นนั้น สีตอนล้างจะเพี้ยน |

ถ้าไฟล์แอปในโปรแกรมเก่าเกินไปสำหรับกล้อง (ตัวที่ทำไว้แค่ A5000 กับ a5100 ถึง a6500 หรือตัวที่เก่ากว่า 0.1.0 Full กับ a7, RX, NEX, HX/WX) โปรแกรมจะไม่ลง และบอกให้ใช้ไฟล์ที่ใหม่กว่า

## วิธีใช้

1. กล้อง: **MENU › Setup › USB Connection › MTP**
2. ดับเบิลคลิกโปรแกรม
3. เสียบสาย USB จากกล้องเข้าคอม แล้วรอ ราว 1 นาที จะขึ้น **"Done!"** สีเขียว
4. ถอดสาย แอปอยู่ใน **MENU › Application List**

ตัวอย่าง: เปิดโปรแกรมก่อนหรือเสียบกล้องก่อนก็ได้ โปรแกรมหากล้องให้ทุก 2 วินาที

## ครั้งแรกที่เปิด (ทำครั้งเดียว)

โปรแกรมไม่ได้ซื้อใบรับรองจาก Microsoft/Apple เครื่องเลยถามก่อน

- **Windows:** ถ้าขึ้น "Windows protected your PC" กด **More info › Run anyway**
- **Mac:** แตก zip แล้วดับเบิลคลิก `M-Film Sony Installer` ถ้าขึ้นว่าเปิดไม่ได้ ไปที่ **System Settings › Privacy & Security** เลื่อนลงล่าง กด **Open Anyway** แล้วเปิดอีกครั้ง

## แอปเวอร์ชันใหม่ ไม่ต้องทำโปรแกรมใหม่

วางไฟล์ `mfilm-<รุ่นกล้อง>-<เวอร์ชัน>.apk` (เช่น `mfilm-a6000-0.1.3_BETA.apk`) ไว้โฟลเดอร์เดียวกับโปรแกรม โปรแกรมจะเลือกไฟล์ที่ใหม่กว่าเอง
หรือกดปุ่ม **"Choose APK…"** แล้วเลือกไฟล์เอง บรรทัดใต้ชื่อโปรแกรมบอกว่าจะลงเวอร์ชันไหน

## ถ้าไม่เจอกล้อง

- เช็กว่ากล้องเปิดอยู่ และ USB Connection เป็น **MTP** (Windows ใช้ Mass Storage ก็ได้)
- ใช้สายที่ส่งข้อมูลได้ (บางเส้นชาร์จไฟได้อย่างเดียว) และเสียบตรงเข้าคอม ไม่ผ่าน hub
- Mac: ปิดแอป Photos / Image Capture ก่อน
- ติดตั้งไม่สำเร็จ: ถอดสาย เสียบใหม่ กด **"Try again"** ถ้ายังไม่ได้ กด **"Copy log"** แล้วส่งมา

## Mac: ขึ้น "Access denied" / "the Mac won't let the installer use it"

ใน log มี `[Errno 13] Access denied (insufficient permissions)` แปลว่า Mac เห็นกล้องแล้ว แต่มีโปรแกรมอื่นจับกล้องไว้ และ macOS ไม่ยอมให้โปรแกรมทั่วไปแย่งกล้องมาถ้าไม่มีสิทธิ์จาก Apple ตัวติดตั้งคอยหยุดบริการกล้องของ macOS (`ptpcamerad`) ให้เองตลอดที่ทำงาน ถ้าข้อความนี้ค้างเกินไม่กี่วินาที มักเป็นเพราะแอปอื่น ลองตามลำดับ:

1. กล้อง: USB Connection เป็น **MTP** (Mass Storage ใช้กับ Mac ไม่ได้)
2. ปิด Photos, Image Capture, Preview, Lightroom, Capture One, Android File Transfer, OpenMTP และแอปกล้อง/มือถืออื่นทั้งหมด ใน Image Capture เลือกกล้อง แล้วตั้ง "Connecting this camera opens" เป็น **No application**
3. ถอดสายกล้อง ปิดโปรแกรม เปิดโปรแกรมใหม่ แล้วเสียบกล้อง
4. Mac ชิป Apple: ถ้าขึ้น "Allow accessory to connect?" กด **Allow**
5. ยังขึ้น "Access denied": เปิดด้วยสิทธิ์ผู้ดูแลระบบหนึ่งครั้ง

   **อ่านก่อน** `sudo` ให้โปรแกรมมีสิทธิ์ผู้ดูแลระบบ (root) เต็มทั้งเครื่อง ไม่ใช่แค่ USB จนกว่าจะปิดหน้าต่าง ทำแบบนี้เฉพาะกับไฟล์ที่เพิ่งแตกจาก zip ที่ดาวน์โหลดจากหน้า releases ทางการเท่านั้น [github.com/HNGSeries/mfilm-sony-film-simulation/releases](https://github.com/HNGSeries/mfilm-sony-film-simulation/releases) ห้ามใช้กับไฟล์ที่มีคนส่งมาหรือได้มาจากที่อื่น

   1. เปิด Terminal (Applications › Utilities › Terminal)
   2. พิมพ์ `cd ` (มีเว้นวรรคต่อท้าย) ลากโฟลเดอร์ที่มี `M-Film Sony Installer.app` มาวางในหน้าต่าง Terminal แล้วกด Return
   3. พิมพ์คำสั่งนี้แล้วกด Return

      ```
      sudo "./M-Film Sony Installer.app/Contents/MacOS/M-Film Sony Installer"
      ```

   4. ใส่รหัส Mac (พิมพ์แล้วไม่ขึ้นตัวอักษร เป็นเรื่องปกติ) แล้วกด Return หน้าต่างเดิมจะเปิดขึ้น

   กล้องอาจหลุดแล้วต่อใหม่เองหนึ่งครั้ง เป็นเรื่องปกติ อย่าถอดสาย ปิดหน้าต่างได้เมื่อขึ้น **"Done!"** สิทธิ์ผู้ดูแลระบบจะหมดไปพร้อมกัน

เบื้องหลังโปรแกรมใช้ Sony-PMCA-RE ของ ma1co (MIT) ตัวเดียวกับ `pmca-console` ที่ใช้อยู่
