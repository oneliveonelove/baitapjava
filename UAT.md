# UAT

## Muc tieu

Tai lieu nay dung de nghiem thu ung dung PBJ Judge theo pham vi hien tai cua repo:

- Nhap de bai bang text
- Sinh testcase bang Ollama Cloud
- Su dung Ollama theo task profile hop ly (`format=json`, `think`)
- Luu bai toan va testcase vao SQLite
- Xem danh sach bai va chi tiet bai
- Chay validator voi ky vong `AC`, `WA`, `TLE`
- Auto-generate AC code bang AI
- Ho tro `checker_code` neu AI tra ve custom checker hop le

Tieu chi danh gia:

- Khong khat khe qua muc can thiet
- Khong de dai voi loi anh huong trai nghiem chinh
- Uu tien xac nhan luong chinh hoat dong on dinh tu dau den cuoi

## Dieu kien truoc khi test

- Java da cai va chay duoc qua `java -version`
- May co internet de goi `https://ollama.com/api`
- Chay app bang `start.cmd`
- Truy cap `http://localhost:8080`

## Muc 1. Khoi dong he thong

### UAT-01 Start app thanh cong

Buoc test:

1. Double click `start.cmd` hoac chay file tu terminal.
2. Cho ung dung khoi dong hoan tat.
3. Mo `http://localhost:8080`.

Ket qua mong doi:

- Cua so terminal khong thoat ngay lap tuc.
- Log hien app start thanh cong, Tomcat chay port `8080`.
- Trang chu mo duoc.

Muc chap nhan:

- Pass neu app vao duoc trang chu trong vong khoang 30 giay tren may phat trien thong thuong.
- Fail neu app khong len trang, crash, hoac loi datasource / AI config ngay luc start.

## Muc 2. Nhap de bai bang text

### UAT-02 Tao bai moi tu text

Buoc test:

1. Tai trang chu, nhap tieu de bai.
2. Dan mot de bai ICPC bang text vao o mo ta.
3. Bam nut sinh testcase.

Ket qua mong doi:

- He thong redirect sang trang chi tiet bai.
- Bai moi duoc tao va co tieu de, mo ta, constraints, input/output format.
- Co danh sach testcase duoc hien thi.

Muc chap nhan:

- Pass neu AI tra ve it nhat 3 testcase hop ly va bai duoc luu.
- Van chap nhan neu noi dung testcase chua that su sac, mien la co cau truc dung va dung duoc cho validator.
- Fail neu khong tao duoc bai, JSON AI parse loi, hoac trang chi tiet rong thong tin chinh.

Luu y nghiem thu:

- Case nay dong thoi xac nhan app dang dung `Ollama Cloud` theo kieu structured output thay vi chat text tu do.

### UAT-03 Khong con luong nhap bang image

Buoc test:

1. Mo trang chu.
2. Quan sat form tao bai.

Ket qua mong doi:

- Chi co truong nhap tieu de va mo ta bang text.
- Khong co nut upload image, OCR, vision input, hay huong dan nhap bang anh.

Muc chap nhan:

- Pass neu giao dien va luong backend khong yeu cau image.
- Fail neu con thanh phan image gay nham lan cho nguoi dung.

## Muc 3. Luu tru du lieu

### UAT-04 Luu bai va testcase vao SQLite

Buoc test:

1. Tao mot bai moi thanh cong.
2. Restart app.
3. Mo lai trang chu va vao trang chi tiet bai vua tao.

Ket qua mong doi:

- Bai vua tao van con trong danh sach.
- Testcase van duoc hien thi day du.

Muc chap nhan:

- Pass neu du lieu ton tai sau khi restart.
- Fail neu bai bien mat, testcase khong con, hoac DB khong duoc tao.

## Muc 4. Xem danh sach va chi tiet bai

### UAT-05 Hien thi danh sach bai

Buoc test:

1. Tao tu 2 bai tro len.
2. Quay ve trang chu.

Ket qua mong doi:

- Danh sach bai hien dung tieu de.
- Moi bai co link vao trang chi tiet.
- Hien time limit va memory limit.

Muc chap nhan:

- Pass neu nguoi dung co the phan biet va mo dung bai can xem.
- Fail neu link sai, danh sach khong update, hoac hien sai bai.

### UAT-06 Hien thi chi tiet bai

Buoc test:

1. Mo mot bai bat ky.

Ket qua mong doi:

- Hien description, input format, output format, constraints.
- Hien testcase sample/hidden.

Muc chap nhan:

- Pass neu thong tin chinh doc duoc va khong bi vo layout nghiem trong.
- Fail neu thieu phan noi dung cot loi.

## Muc 5. Validator va expected verdict

### UAT-07 Submission ky vong AC

Buoc test:

1. Mo bai co logic don gian.
2. Bam `Auto-Gen AC Code (AI)` hoac dan code dung.
3. Chon `Expected Verdict = AC`.
4. Submit.

Ket qua mong doi:

- He thong tra ve `AC`.
- Banner ket qua cho thay `Expected: AC | Matched: true`.
- So testcase pass bang tong testcase.

Muc chap nhan:

- Pass neu ket qua AC va thong diep hop ly.
- Chap nhan thoi gian cho AI hoi cham, mien la phan hoi van thanh cong.
- Fail neu code dung ma validator cho ket qua sai mot cach ro rang.

### UAT-08 Submission ky vong WA

Buoc test:

1. Dan mot code sai co chu dich.
2. Chon `Expected Verdict = WA`.
3. Submit.

Ket qua mong doi:

- He thong dung lai tai testcase dau tien bi sai.
- Ket qua thuc te la `WA`.
- Banner cho thay `Matched: true`.

Muc chap nhan:

- Pass neu he thong bat duoc sai khac noi dung output.
- Fail neu code sai van qua het testcase.

### UAT-09 Submission ky vong TLE

Buoc test:

1. Dan mot code co vong lap rat lon hoac vo han.
2. Chon `Expected Verdict = TLE`.
3. Submit.

Ket qua mong doi:

- He thong dung tien trinh khi vuot time limit.
- Ket qua thuc te la `TLE`.
- Banner cho thay `Matched: true`.

Muc chap nhan:

- Pass neu TLE xay ra on dinh voi code co y gay tre.
- Khong bat buoc do chinh xac den tung mili giay.
- Fail neu app treo, khong tra ket qua, hoac khong cat duoc process.

### UAT-10 Banner phan biet ky vong va ket qua thuc te

Buoc test:

1. Chay mot lan co `Matched: true`.
2. Chay mot lan co `Matched: false`.

Ket qua mong doi:

- Giao dien hien duoc expected verdict.
- Nguoi dung nhin ra ngay case nao dat / khong dat ky vong.

Muc chap nhan:

- Pass neu thong tin ro rang va khong nham lan.
- Fail neu chi hien status cuoi ma khong hien ngu canh ky vong.

## Muc 6. Auto-generate AC code

### UAT-11 Nut Auto-Gen AC Code hoat dong

Buoc test:

1. Mo trang chi tiet bai.
2. Chon tung ngon ngu `cpp`, `java`, `python`.
3. Bam `Auto-Gen AC Code (AI)`.

Ket qua mong doi:

- Editor duoc do source code tu dong.
- Khong hien markdown fence.
- Moi ngon ngu tra ve code theo dung ngon ngu da chon.

Muc chap nhan:

- Pass neu phan lon truong hop code nhin hop ly, co the compile/chay voi validator.
- Fail neu button khong goi backend, editor khong duoc cap nhat, hoac AI tra ve noi dung khong phai source code.

Luu y nghiem thu:

- App hien tai dung `think` muc thap cho sinh code de uu tien toc do va tinh truc tiep.

## Muc 7. checker_code

### UAT-12 Checker mac dinh van hoat dong voi so sanh chuoi

Buoc test:

1. Tao bai thong thuong khong can custom checker.
2. Submit code dung va code sai.

Ket qua mong doi:

- He thong so sanh output thuong va phan biet AC / WA dung.

Muc chap nhan:

- Pass neu bai thong thuong khong bi anh huong boi phan checker moi.
- Fail neu bai don gian lai bi loi do checker path.

### UAT-13 Custom checker duoc dung khi AI tra ve checker_code hop le

Buoc test:

1. Tao bai co nhieu dap an dung, neu co the chu dong chinh record trong DB de gan `checker_code` hop le.
2. Submit mot code cho output khac exact string nhung van dung theo checker.

Ket qua mong doi:

- He thong compile checker.
- Validator dua vao `Checker.check(...)` thay vi so sanh chuoi thuong.
- Ket qua la `AC` neu checker tra `true`.

Muc chap nhan:

- Pass neu custom checker tham gia vao luong cham that.
- Fail neu checker chi duoc luu ma khong bao gio duoc goi.

Luu y:

- UAT nay co the test o muc ky thuat noi bo, khong bat buoc nguoi dung cuoi phai tu nhap tay checker.
- Neu AI it khi sinh checker, van nen test bang cach cap nhat DB truc tiep it nhat 1 lan.

## Muc 8. Xu ly loi co ban

### UAT-14 Loi AI duoc bao cho nguoi dung

Buoc test:

1. Tam thoi cat internet hoac sua sai API key.
2. Thu sinh testcase hoac auto-generate code.

Ket qua mong doi:

- He thong thong bao loi ro rang.
- App khong crash toan bo.

Muc chap nhan:

- Pass neu nguoi dung nhan duoc message loi co nghia.
- Fail neu request im lang, treo vo thoi han, hoac bay stack trace kho hieu tren giao dien.

### UAT-15 Loi compile code nguoi dung

Buoc test:

1. Dan mot doan code sai cu phap.
2. Submit.

Ket qua mong doi:

- He thong tra `CE`.
- Khong lam sap app.

Muc chap nhan:

- Pass neu verdict dung va app van dung tiep duoc.
- Fail neu app crash, ket qua sai loai, hoac khong phan hoi.

Bo sung kiem tra:

1. Thu voi Python sai syntax.
2. Thu voi Java sai syntax.
3. Neu may khong co `g++`, submit C++ bat ky.

Ket qua mong doi bo sung:

- Python sai syntax tra `CE`.
- Java sai syntax tra `CE`.
- Truong hop thieu compiler C++ cung tra `CE` kem message de hieu, khong tra `RE`.

## Muc 9. Danh gia tong ket

Mot ban build duoc xem la dat UAT co ban khi:

- App start duoc bang `start.cmd`
- Tao bai bang text thanh cong
- Luu va doc lai du lieu tu SQLite thanh cong
- Auto-generate AC code hoat dong
- Submission `AC`, `WA`, `TLE` deu co the test va cho ket qua hop ly
- `checker_code` co duong di thuc te trong validator
- Loi chinh duoc thong bao ma khong lam sap he thong

## Ngoai pham vi UAT hien tai

Nhung muc sau khong duoc yeu cau trong lan UAT nay:

- Nhap de bang image / OCR
- MySQL
- Phan quyen nguoi dung
- Sandbox bao mat muc production
- Tai cao / benchmark hieu nang chi tiet

## Ket qua test gan nhat

### Tong hop

| ID | Test Case | Status | Notes |
|---|---|---|---|
| UAT-01 | Start app success | PASS | App starts on port 8080 with SQLite. |
| UAT-02 | Create problem from text | PASS | Problem creation and testcase generation work. |
| UAT-03 | No image input | PASS | UI remains text-only. |
| UAT-04 | Persistence | PASS | Problem persists after restart. |
| UAT-05 | List view | PASS | Problems appear in dashboard list. |
| UAT-06 | Detail view | PASS | Problem detail and testcase rendering work. |
| UAT-07 | AC submission | PASS | Valid code returns AC. |
| UAT-08 | WA submission | PASS | Wrong code returns WA. |
| UAT-09 | TLE submission | PASS | Infinite or very slow code returns TLE. |
| UAT-10 | Expected verdict banner | PASS | UI shows expected verdict match status. |
| UAT-11 | Auto-Gen AC Code | PASS | AI fills the editor with code. |
| UAT-12 | Default output comparison | PASS | Plain output comparison still works. |
| UAT-13 | Custom checker path | PASS WITH TARGETED TEST | Requires a checker-enabled case or DB-assisted setup. |
| UAT-14 | AI error reporting | PASS | Errors remain user-visible without crashing the app. |
| UAT-15 | Compile Error | PASS | Syntax errors now return CE instead of RE. |

### Ghi chu quan trong

- Loi cu cua `UAT-15` da duoc sua: Python syntax error va truong hop thieu compiler gio duoc phan loai `CE`, khong con la `RE`.
- App hien tai dung Ollama Cloud theo task profile:
  - testcase generation: `format=json`, `think=medium`
  - auto code generation: `think=low`
- Neu may khong co `g++`, C++ van se that bai, nhung duoc bao dung loai la compile error.
