# แผนที่สำหรับพัฒนา Haku v2 (มือถือ)

เปิดไฟล์เดียวที่ตรงกับคำถาม ไม่ต้องอ่านทั้งชุด

| คำถาม | ไฟล์ |
|---|---|
| ฟีเจอร์นี้อยู่ที่ไหน เริ่มแก้ที่ไฟล์ใด | [FEATURE-MAP.md](FEATURE-MAP.md) |
| ข้อมูลเก็บที่ไหน โปรเซสใดทำงาน เครือข่ายคุยกันอย่างไร | [BACKEND-MAP.md](BACKEND-MAP.md) |
| หน้าจอนี้ตรงกับหน้าใดใน artifact สีและฟอนต์ใช้ค่าใด | [FRONTEND-MAP.md](FRONTEND-MAP.md) |
| มีอะไรต้องระวังก่อนแก้ และผลิตภัณฑ์แจ้งเตือนผู้ใช้เรื่องใด | [ALERTS.md](ALERTS.md) |
| ถึงไหนแล้ว ถัดไปทำอะไร อะไรรอเจ้าของ | [ROADMAP.md](ROADMAP.md) |

เอกสารชุดคู่กันอยู่ที่ haku-desktop/docs/dev สถานะรายวันอยู่ใน `plan:STATUS.md` ซึ่งใหม่กว่าเสมอ

## ทำงานหนึ่งรอบ

1. เปิด FEATURE-MAP เพื่อหาไฟล์เริ่มต้น แล้วเปิดหัวข้อของพื้นที่นั้นใน ALERTS
2. ถ้างานแตะหน้าจอ ให้ตรวจ artifact ก่อนตามหัวข้อถัดไป
3. แก้โค้ดพร้อมเทสต์
4. แก้แถวที่เกี่ยวข้องในแผนที่ในรอบเดียวกัน
5. รัน `node docs/dev/check.mjs` จนไม่มีรายการค้าง

## ตามการเปลี่ยนแปลงของโค้ด

`docs/dev/check.mjs` อ่านทุกชื่อไฟล์และ symbol ที่อยู่ใน backtick แล้วเทียบกับ repo จริง ไฟล์ที่ย้าย ลบ หรือเปลี่ยนชื่อจะขึ้นเป็นรายการค้าง ไฟล์สำคัญที่เพิ่มใหม่แต่ยังไม่มีในแผนที่ก็ขึ้นเช่นกัน กลุ่มไฟล์ที่บังคับอยู่ใน `cover` ของ `docs/dev/map.json`

```bash
node docs/dev/check.mjs            # ตรวจครั้งเดียว
node docs/dev/check.mjs --watch    # ตรวจใหม่ทุกครั้งที่ไฟล์เปลี่ยน
```

ตัวตรวจรู้แค่ว่าชื่อยังมีอยู่ ไม่รู้ว่าคำอธิบายยังถูกต้อง คนแก้โค้ดต้องแก้คำอธิบายเอง

git hook `post-commit` เรียกตัวตรวจหลังทุก commit และเตือนโดยไม่ขวาง hook ไม่ติดไปกับ repo เครื่องใหม่ให้รันคำสั่งนี้หนึ่งครั้ง

```bash
printf '\n# docs-dev-check\n[ ! -f docs/dev/check.mjs ] || node docs/dev/check.mjs || true\n' >> .git/hooks/post-commit && chmod +x .git/hooks/post-commit
```

## ตามการเปลี่ยนแปลงของ artifact

ต้นแบบหน้าจอคือ https://claude.ai/artifact/4HG9UnaDpFBqXWyYKraz4M สำเนาในเครื่องอยู่ที่ D:\Artifact\Haku\Haku โครงแอปใหม่\project

สคริปต์อ่านเว็บเองไม่ได้เพราะ artifact เป็นส่วนตัว Claude ต้องเป็นคนดึง

1. เรียก `get_artifact` แล้วเทียบ version กับ `artifact.version` ใน `docs/dev/map.json` ถ้าตรงกันให้หยุดที่ขั้นนี้
2. ถ้าไม่ตรง เรียก `list_files` แล้วใช้ `read_file` ดึงหน้า `project/` ที่ sha256 เปลี่ยนมาทับสำเนาในเครื่อง
3. รัน `node docs/dev/check.mjs --artifact "<โฟลเดอร์ project>"` เพื่อดูว่าหน้าใดใหม่ เปลี่ยน หรือถูกลบ
4. แก้แถวของหน้านั้นใน FRONTEND-MAP รวมถึงสีและฟอนต์ถ้าเปลี่ยน
5. รันคำสั่งเดิมพร้อม `--write` แล้วแก้ `artifact.version` ให้ตรง
