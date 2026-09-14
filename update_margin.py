import os

directory = 'app/src/main/res/layout'
for filename in os.listdir(directory):
    if not filename.startswith('page_'): continue
    filepath = os.path.join(directory, filename)
    with open(filepath, 'r', encoding='utf-8') as f:
        content = f.read()
    
    hud_index = content.find('id="@+id/tvGlobalHud"')
    if hud_index != -1:
        end_idx = content.find('/>', hud_index)
        if end_idx != -1:
            hud_block = content[hud_index:end_idx]
            new_hud_block = hud_block.replace('android:layout_marginBottom="16dp"', 'android:layout_marginBottom="2dp"')
            content = content[:hud_index] + new_hud_block + content[end_idx:]

    with open(filepath, 'w', encoding='utf-8') as f:
        f.write(content)
