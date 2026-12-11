#!/data/data/com.termux/files/usr/bin/bash
# رفع مشروع LUN-Gx3pro إلى GitHub من Termux (يشغّل GitHub Actions تلقائياً عند الدفع إلى main).
# تشغيل:  bash termux-push.sh
set -euo pipefail

# ---------- عدّل هذه القيم مرة واحدة (أو اتركها وسيسألك السكربت) ----------
GH_USER="${GH_USER:-}"          # اسم مستخدم GitHub
GH_REPO="${GH_REPO:-}"          # اسم المستودع (موجود أو جديد فارغ)
BRANCH="${BRANCH:-beta}"        # beta = نسخة تجريبية (تُبنى ولا تُنشر)؛ main = إصدار مستقر (android-ci.yml)
GIT_NAME="${GIT_NAME:-$GH_USER}"
GIT_EMAIL="${GIT_EMAIL:-}"      # بريدك أو <user>@users.noreply.github.com
# -------------------------------------------------------------------------

command -v git >/dev/null || pkg install -y git
[ -n "$GH_USER" ]  || read -rp "GitHub username: " GH_USER
[ -n "$GH_REPO" ]  || read -rp "Repository name : " GH_REPO
[ -n "$GIT_NAME" ] || GIT_NAME="$GH_USER"
[ -n "$GIT_EMAIL" ] || GIT_EMAIL="${GH_USER}@users.noreply.github.com"

# التوكن: Personal Access Token بصلاحية repo (و workflow لأن المشروع فيه .github/workflows).
# يُقرأ بدون إظهاره ولا يُحفظ في .git/config ولا في سجل الأوامر.
if [ -z "${GH_TOKEN:-}" ]; then read -rsp "GitHub token (hidden): " GH_TOKEN; echo; fi

cd "$(dirname "$0")"

AUTH="$(printf 'x-access-token:%s' "$GH_TOKEN" | base64 -w0)"
gitauth() { git -c http.extraHeader="Authorization: Basic ${AUTH}" "$@"; }

FRESH=0
if [ ! -d .git ]; then git init -q -b "$BRANCH"; FRESH=1; else git checkout -q -B "$BRANCH"; fi
git config user.name  "$GIT_NAME"
git config user.email "$GIT_EMAIL"

git remote remove origin 2>/dev/null || true
git remote add origin "https://github.com/${GH_USER}/${GH_REPO}.git"   # بدون توكن

# مستودع موجود وله تاريخ؟ ضع الإيداع الجديد فوق تاريخه (بدون --force ولا فقدان أي شيء).
if [ "$FRESH" = 1 ] && gitauth fetch -q origin "$BRANCH" 2>/dev/null; then
  git reset -q --soft FETCH_HEAD
  echo "تم العثور على تاريخ سابق في GitHub: سيُضاف الإيداع الجديد فوقه."
fi

git add -A
if git diff --cached --quiet; then
  echo "لا توجد تغييرات جديدة للإيداع."
else
  APP_VER=$(grep -m1 'versionName' app/build.gradle.kts | sed -E 's/.*"([^"]+)".*/\1/' || echo "unknown")
  APP_CODE=$(grep -m1 'versionCode' app/build.gradle.kts | grep -oE '[0-9]+' | head -1 || echo "0")
  COMMIT_MSG="${COMMIT_MSG:-LUN-Gx3pro v${APP_VER} (code ${APP_CODE}) [${BRANCH}]}"
  git commit -q -m "$COMMIT_MSG"
fi

# التوكن يُمرَّر لأمر الدفع فقط عبر ترويسة مؤقتة
if ! gitauth push -u origin "$BRANCH"; then
  echo
  echo "فشل الدفع. تحقق من: اسم المستخدم/المستودع، وصلاحيات التوكن (repo + workflow)."
  echo "(لا تستعمل --force إلا إذا كنت متأكداً أنك تريد استبدال ما في GitHub.)"
  exit 1
fi
unset GH_TOKEN AUTH
echo
echo "تم الرفع. تابع البناء: https://github.com/${GH_USER}/${GH_REPO}/actions"
