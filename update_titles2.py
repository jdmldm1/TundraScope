import os
import glob
import re

layout_dir = r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout"

def update_layouts():
    pattern = os.path.join(layout_dir, "page_*.xml")
    for file_path in glob.glob(pattern):
        with open(file_path, "r", encoding="utf-8") as f:
            content = f.read()

        def replacer(match):
            block = match.group(0)
            block = block.replace('android:layout_marginTop="4dp"', 'android:layout_marginTop="0dp"')
            block = block.replace('android:layout_marginTop="8dp"', 'android:layout_marginTop="0dp"')
            block = block.replace('android:textSize="24sp"', 'android:textSize="16sp"')
            block = block.replace('android:paddingVertical="8dp"', 'android:paddingVertical="4dp"')
            return block

        new_content = re.sub(r'<TextView[^>]*android:id="@+id/tvPageTitle"[^>]*/>', replacer, content)

        if content != new_content:
            with open(file_path, "w", encoding="utf-8") as f:
                f.write(new_content)
            print(f"Updated {os.path.basename(file_path)}")

if __name__ == "__main__":
    update_layouts()
