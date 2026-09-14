import os
import glob

layout_dir = r"C:\Users\JandL\code\AutoScope OBD\app\src\main\res\layout"

def update_layouts():
    pattern = os.path.join(layout_dir, "page_*.xml")
    for file_path in glob.glob(pattern):
        with open(file_path, "r", encoding="utf-8") as f:
            lines = f.readlines()

        new_lines = []
        in_title = False
        changed = False

        for line in lines:
            if 'id="@+id/tvPageTitle"' in line:
                in_title = True
            
            if in_title:
                if 'android:layout_marginTop="4dp"' in line:
                    line = line.replace('android:layout_marginTop="4dp"', 'android:layout_marginTop="0dp"')
                    changed = True
                if 'android:layout_marginTop="8dp"' in line:
                    line = line.replace('android:layout_marginTop="8dp"', 'android:layout_marginTop="0dp"')
                    changed = True
                if 'android:textSize="24sp"' in line:
                    line = line.replace('android:textSize="24sp"', 'android:textSize="16sp"')
                    changed = True
                if 'android:paddingVertical="8dp"' in line:
                    line = line.replace('android:paddingVertical="8dp"', 'android:paddingVertical="4dp"')
                    changed = True
                
                if '/>' in line or '</TextView>' in line:
                    in_title = False
                    
            new_lines.append(line)

        if changed:
            with open(file_path, "w", encoding="utf-8") as f:
                f.writelines(new_lines)
            print(f"Updated {os.path.basename(file_path)}")

if __name__ == "__main__":
    update_layouts()
