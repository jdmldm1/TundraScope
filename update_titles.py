import os
import glob
import re

layout_dir = r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout"

def update_layouts():
    pattern = os.path.join(layout_dir, "page_*.xml")
    for file_path in glob.glob(pattern):
        with open(file_path, "r", encoding="utf-8") as f:
            content = f.read()

        # We want to replace properties inside the tvPageTitle TextView tag.
        # It looks like:
        #     <TextView
        #         android:id="@+id/tvPageTitle"
        #         ...
        #         android:layout_marginTop="4dp"
        #         ...
        #         android:textSize="24sp"
        
        # We can just replace the specific lines.
        new_content = re.sub(r'(android:id="@+id/tvPageTitle"[\s\S]*?)android:layout_marginTop="4dp"', r'\1android:layout_marginTop="0dp"', content)
        new_content = re.sub(r'(android:id="@+id/tvPageTitle"[\s\S]*?)android:layout_marginTop="8dp"', r'\1android:layout_marginTop="0dp"', new_content)
        new_content = re.sub(r'(android:id="@+id/tvPageTitle"[\s\S]*?)android:textSize="24sp"', r'\1android:textSize="16sp"', new_content)
        new_content = re.sub(r'(android:id="@+id/tvPageTitle"[\s\S]*?)android:paddingVertical="8dp"', r'\1android:paddingVertical="4dp"', new_content)

        if content != new_content:
            with open(file_path, "w", encoding="utf-8") as f:
                f.write(new_content)
            print(f"Updated {os.path.basename(file_path)}")

if __name__ == "__main__":
    update_layouts()
