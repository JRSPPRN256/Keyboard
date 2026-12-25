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
| 上段のキーを長押し | 数字を入れる |
| ，．を長押し | ？と！を入れる |
| ⇧ を2回タップ | 大文字に固定する |

長音（ー）と促音（っ）はなぞらなくてかまいません．「コーヒー」は `kohi`，「学校」は `gakou` となぞります．

句読点は，候補欄の左端で `，．` `、。` `，。` `,.` を切り替えられます．

## ビルド

JDK 17以上，Android SDK（API 37），Python 3が必要です．

```sh
python tools/fetch_sources.py
gradle :dicttool:run --args="build ../dict-src ../app/src/main/assets/dict extra-en.tsv"
gradle :engine:test :dicttool:test :app:lintRelease :app:assembleRelease
```

APKは `app/build/outputs/apk/release/app-release.apk` にできます．署名はデバッグ用の鍵なので，自分の端末に入れるためのものです．配布するときは専用の鍵が要ります．

辞書の元データ（約97MB）と変換後の辞書は，リポジトリに含めていません．

## ジャンルの傾向

ジャンルごとの文章（`ja_<ジャンル名>.tsv` と `en_<ジャンル名>.txt`）から，次のコマンドで加点表を作ります．`.tsv` は「表記」と「読み」をタブで区切った形式です．

```sh
gradle :dicttool:run --args="genre ../app/src/main/assets/dict <corpus_genreのパス> ../app/src/main/assets/genre"
```

表示名は `app/src/main/assets/genre/index.tsv` に `ジャンル名<TAB>表示名` の形で書きます．このファイルがない間は，設定画面にジャンルの項目が出ません．

## 構成

設計は [docs/design.md](docs/design.md) にあります．データのライセンスは [licenses.txt](app/src/main/assets/licenses.txt) にまとめています．

## 制約

- TalkBackでのキーの読み上げには対応していません．
- 物理キーボードからの入力は変換しません．
