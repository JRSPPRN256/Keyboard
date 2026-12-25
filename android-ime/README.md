# なぞりIME

ローマ字のキーボード1つで，日本語と英語を切り替えずに入力できるAndroid用のIMEです．キーをなぞる入力（スワイプ）とタップの両方に対応し，キー配列はスワイプ用に最適化したものを使います．

```
x p y m r o u w f z
 v b l e a k s j q
   g d n i h t c
```

- `kyouhagoogledekensaku` と打つと「今日はgoogleで検索」になります．
- `kyouha`，`ikimashita` のように，助詞や語尾まで1回でなぞれます．
- 変換，学習，ユーザー辞書は，すべて端末の中で処理します．通信の権限は持ちません．

## 使い方

| 操作 | 動き |
|---|---|
| 文字をなぞる | 単語を入力する．英単語の間の空白は自動で入る |
| 候補をタップ | その語に置き換える．なぞった語の別の読みも候補に出る |
| 空白キー | 日本語の後は次の候補を選ぶ．英語の後は空白を入れる |
| 入力中の文字をタップ | その文節の候補を出す |
| 地球のキーをタップ | ほかのキーボードに切り替える |
| 地球のキーを長押し | キーボードの一覧から選ぶ |
| 上段のキーを長押し | 数字を入れる |
| ，．を長押し | ？と！を入れる |
| ⇧ を2回タップ | 大文字に固定する |

長音（ー）と促音（っ）はなぞらなくてかまいません．「コーヒー」は `kohi`，「学校」は `gakou` となぞります．

句読点は，候補欄の左端で `，．` `、。` `，。` `,.` を切り替えられます．

## ビルド

JDK 17以上，Android SDK（API 37），Python 3が必要です．

```sh
python tools/fetch_sources.py
gradle :dicttool:run --args="build ../dict-src ../app/src/main/assets/dict extra-en.tsv extra-ja.tsv"
gradle :engine:test :dicttool:test :app:lintRelease :app:assembleRelease
```

APKは `app/build/outputs/apk/release/app-release.apk` にできます．署名はデバッグ用の鍵なので，自分の端末に入れるためのものです．配布するときは専用の鍵が要ります．

辞書の元データ（約97MB）と変換後の辞書は，リポジトリに含めていません．

## 辞書に言葉を足す

元の辞書にない言葉は，次のファイルに1行ずつ書いて，辞書を作り直します．自分だけが使う言葉は，アプリの「辞書」から登録できます．

| ファイル | 書き方 |
|---|---|
| `dicttool/extra-ja.tsv` | `読み<TAB>表記<TAB>コスト`．コストは5000で普通，7000で珍しい言葉．すでにある言葉は，コストだけが変わる |
| `dicttool/extra-en.tsv` | `単語<TAB>頻度`．頻度は0〜255 |

「三時／3時」のような数字と単位は，`NumberWords.kt` が読みの変化（いっぷん，さんぼん）も含めて作ります．

## 配列を差し替える

配列の定義は，`engine` の `KeyLayout.kt` にある `KeyLayout.SWIPE` の1か所だけです．ここを書き換えると，画面のキーとなぞりの認識の両方が変わります．文字数は，上から10，9，7にしてください．上段は長押しの数字，下段は両端の⇧と⌫に合わせてあるためです．

## ジャンルの傾向

ジャンルごとの文章（`ja_<ジャンル名>.tsv` と `en_<ジャンル名>.txt`）から，次のコマンドで加点表を作ります．`.tsv` は「表記」と「読み」をタブで区切った形式です．

```sh
gradle :dicttool:run --args="genre ../app/src/main/assets/dict <corpus_genreのパス> ../app/src/main/assets/genre"
```

表示名は `app/src/main/assets/genre/index.tsv` に `ジャンル名<TAB>表示名` の形で書きます．今は，日常・学校，推し活・ネットスラング，スポーツ，あらたまった文章，IT・技術の5つがあり，最初はすべてオンです．設定画面で選べます．

## 精度を測る

`gradle :dicttool:run --args="…"` で実行します．測定結果は [docs/report.md](docs/report.md) にあります．

| コマンド | 内容 |
|---|---|
| `convert <辞書> cases/conversion.tsv` | 決まった例文の変換と，日英の判定 |
| `corpus <辞書> <corpus_genreのパス> [誤りの出力先] [dev]` | ジャンル別の文章の変換．`dev` を付けると，改善に使う側の文章で測る |
| `swipe <辞書> <語数> <乱数の種> [corpus_genreのパス]` | 模擬したなぞりの認識 |
| `try <辞書> [ジャンルのフォルダ]` | 標準入力のローマ字を変換し，候補を表示する |

## 構成

設計は [docs/design.md](docs/design.md)，テスト結果は [docs/report.md](docs/report.md) にあります．データのライセンスは [licenses.txt](app/src/main/assets/licenses.txt) にまとめています．

## 制約

- 1回でなぞれるのは，1つの単語とそれに続く助詞や語尾までです．「来週金曜日の」のように単語が2つ以上続くときは，分けてなぞります．
- TalkBackでのキーの読み上げには対応していません．
- 物理キーボードからの入力は変換しません．
