import os
import re

directory = 'app/src/main/res/layout'
for filename in os.listdir(directory):
    if not filename.startswith('page_'): continue
    filepath = os.path.join(directory, filename)
    with open(filepath, 'r', encoding='utf-8') as f:
        content = f.read()
    
    # 1. Remove the incorrectly added constraint everywhere
    content = content.replace(
        'app:layout_constraintBottom_toBottomOf="parent"\n        app:layout_constraintEnd_toEndOf="parent"',
        'app:layout_constraintBottom_toBottomOf="parent"'
    )
    
    # 2. Add it correctly ONLY to tvGlobalHud
    # Find tvGlobalHud and add it carefully
    hud_index = content.find('id="@+id/tvGlobalHud"')
    if hud_index != -1:
        # extract the text from hud_index to the end of the tag />
        end_idx = content.find('/>', hud_index)
        if end_idx != -1:
            hud_block = content[hud_index:end_idx]
            if 'app:layout_constraintEnd_toEndOf' not in hud_block:
                new_hud_block = hud_block.replace(
                    'app:layout_constraintBottom_toBottomOf="parent"',
                    'app:layout_constraintBottom_toBottomOf="parent"\n        app:layout_constraintEnd_toEndOf="parent"'
                )
                content = content[:hud_index] + new_hud_block + content[end_idx:]

    with open(filepath, 'w', encoding='utf-8') as f:
        f.write(content)
