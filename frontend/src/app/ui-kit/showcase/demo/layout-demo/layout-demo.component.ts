import { Component, OnInit, OnDestroy, AfterViewInit, ViewChild, ElementRef, ViewEncapsulation } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { IconButtonComponent } from '../../../components/icon-button/icon-button.component';
import { RecordingButtonComponent } from '../../../components/recording-button/recording-button.component';
import { StatBlockComponent } from '../../../components/stat-block/stat-block.component';
import { SkillRowComponent } from '../../../components/skill-row/skill-row.component';
import { TooltipIconComponent } from '../../../components/tooltip-icon/tooltip-icon.component';
import { ProficiencyLabelComponent } from '../../../components/proficiency-label/proficiency-label.component';
import { LevelBadgeComponent } from '../../../components/level-badge/level-badge.component';
import { HpBadgeComponent } from '../../../components/hp-badge/hp-badge.component';
import { DefensesBadgeComponent, DefenseKind } from '../../../components/defenses-badge/defenses-badge.component';

@Component({
  selector: 'app-layout-demo',
  standalone: true,
  imports: [CommonModule, RouterModule, IconButtonComponent, RecordingButtonComponent, StatBlockComponent, SkillRowComponent, TooltipIconComponent, ProficiencyLabelComponent, LevelBadgeComponent, HpBadgeComponent, DefensesBadgeComponent],
  templateUrl: './layout-demo.component.html',
  styleUrls: [
    '../../../styles/ui-kit.scss',
    './layout-demo.component.scss'
  ],
  encapsulation: ViewEncapsulation.None
})
export class LayoutDemoComponent implements OnInit, AfterViewInit, OnDestroy {
  @ViewChild('chatColumn') chatColumn!: ElementRef<HTMLDivElement>;

  activeTab: 'skills' | 'actions' | 'backpack' | 'spells' | 'summary' = 'skills';
  activeSpellCategory: 'all' | 'cantrips' | 'class-features' | 'racial-features' = 'all';
  activeInventoryCategory: 'all' | 'weapons' | 'armor' | 'consumables' | 'tools' | 'miscellaneous' = 'all';

  // Currency data (D&D coins)
  currency = {
    platinum: 5,
    gold: 127,
    silver: 34,
    copper: 18
  };

  // Mock defenses data
  mockDefenses: { [damageType: string]: DefenseKind } = {
    'fire': 'resistant',
    'cold': 'resistant',
    'poison': 'immune',
    'necrotic': 'vulnerable'
  };

  // Mock data for Actions tab
  quickActions = [
    {
      name: 'Rapier +1',
      type: 'WEAPON',
      category: 'Weapons',
      description: 'A finely crafted rapier with a +1 enchantment',
      attack: '+7 to hit',
      damage: '1d8+4 piercing',
      equipped: true
    },
    {
      name: 'Shortbow',
      type: 'WEAPON',
      category: 'Weapons',
      description: 'A simple shortbow for ranged attacks',
      attack: '+6 to hit',
      damage: '1d6+3 piercing',
      range: '80/320 ft',
      equipped: true
    },
    {
      name: 'Sneak Attack',
      type: 'ABILITY',
      category: 'Class Features',
      description: 'Once per turn, you can deal an extra 3d6 damage to one creature you hit with an attack if you have advantage',
      damage: '3d6',
      uses: { current: 0, max: 0, type: 'unlimited' }
    },
    {
      name: 'Cunning Action',
      type: 'ABILITY',
      category: 'Class Features',
      description: 'Take a bonus action to Dash, Disengage, or Hide',
      uses: { current: 0, max: 0, type: 'unlimited' }
    },
    {
      name: 'Uncanny Dodge',
      type: 'ABILITY',
      category: 'Class Features',
      description: 'When an attacker you can see hits you with an attack, you can use your reaction to halve the attack\'s damage',
      uses: { current: 0, max: 0, type: 'unlimited' }
    },
    {
      name: 'Potion of Healing',
      type: 'CONSUMABLE',
      category: 'Consumables',
      description: 'A potion that restores hit points',
      effect: 'Heal 2d4+2',
      quantity: 3
    }
  ];

  // Mock data for Backpack tab
  inventoryItems = {
    'Weapons': [
      {
        name: 'Rapier +1',
        description: 'A finely crafted rapier with a +1 enchantment',
        quantity: 1,
        equipped: true,
        properties: 'Finesse, light'
      },
      {
        name: 'Shortbow',
        description: 'A simple shortbow for ranged attacks',
        quantity: 1,
        equipped: true,
        properties: 'Ammunition, two-handed, range 80/320'
      },
      {
        name: 'Dagger',
        description: 'A versatile dagger',
        quantity: 2,
        equipped: false,
        properties: 'Finesse, light, thrown 20/60'
      }
    ],
    'Armor': [
      {
        name: 'Studded Leather Armor',
        description: 'Light armor made of tough leather with metal studs',
        quantity: 1,
        equipped: true,
        ac: '12 + DEX modifier'
      },
      {
        name: 'Cloak of Elvenkind',
        description: 'A magical cloak that grants advantage on Stealth checks',
        quantity: 1,
        equipped: true,
        properties: 'Advantage on Stealth'
      }
    ],
    'Consumables': [
      {
        name: 'Potion of Healing',
        description: 'Restores 2d4+2 hit points',
        quantity: 3,
        equipped: false
      },
      {
        name: 'Antitoxin',
        description: 'Grants advantage on saving throws against poison',
        quantity: 1,
        equipped: false
      }
    ],
    'Tools': [
      {
        name: 'Thieves\' Tools',
        description: 'A set of tools for picking locks and disarming traps',
        quantity: 1,
        equipped: true,
        proficiency: 'Expertise'
      },
      {
        name: 'Poisoner\'s Kit',
        description: 'Tools for crafting and applying poisons',
        quantity: 1,
        equipped: false,
        proficiency: 'Proficient'
      }
    ],
    'Miscellaneous': [
      {
        name: 'Rope (50 ft)',
        description: 'Hempen rope',
        quantity: 1,
        equipped: false
      },
      {
        name: 'Grappling Hook',
        description: 'A hook for climbing',
        quantity: 1,
        equipped: false
      },
      {
        name: 'Lantern, Hooded',
        description: 'Casts bright light in a 30-foot radius',
        quantity: 1,
        equipped: false
      },
      {
        name: 'Oil Flask',
        description: 'Can be used as fuel or thrown as a weapon',
        quantity: 5,
        equipped: false
      }
    ]
  };

  // Mock data for Spells tab
  spellsAndAbilities = {
    'Cantrips': [
      {
        name: 'Minor Illusion',
        description: 'You create a sound or an image of an object within range that lasts for the duration',
        castingTime: 'Action',
        range: '30 feet',
        duration: '1 minute',
        isPassive: false,
        uses: { current: 0, max: 0, type: 'unlimited' }
      },
      {
        name: 'Prestidigitation',
        description: 'You create a minor magical effect within range',
        castingTime: 'Action',
        range: '10 feet',
        duration: 'Up to 1 hour',
        isPassive: false,
        uses: { current: 0, max: 0, type: 'unlimited' }
      }
    ],
    'Class Features': [
      {
        name: 'Sneak Attack',
        description: 'Once per turn, you can deal an extra 3d6 damage to one creature you hit with an attack if you have advantage',
        isPassive: true,
        active: true
      },
      {
        name: 'Cunning Action',
        description: 'Take a bonus action to Dash, Disengage, or Hide',
        castingTime: 'Bonus Action',
        isPassive: false,
        uses: { current: 0, max: 0, type: 'unlimited' }
      },
      {
        name: 'Uncanny Dodge',
        description: 'When an attacker you can see hits you with an attack, you can use your reaction to halve the attack\'s damage',
        castingTime: 'Reaction',
        isPassive: false,
        uses: { current: 0, max: 0, type: 'unlimited' }
      },
      {
        name: 'Evasion',
        description: 'When you are subjected to an effect that allows a DEX saving throw to take half damage, you instead take no damage on success',
        isPassive: true,
        active: true
      }
    ],
    'Racial Features': [
      {
        name: 'Fey Ancestry',
        description: 'You have advantage on saving throws against being charmed, and magic can\'t put you to sleep',
        isPassive: true,
        active: true
      },
      {
        name: 'Trance',
        description: 'Elves don\'t need to sleep. Instead, they meditate deeply for 4 hours a day',
        isPassive: true,
        active: true
      },
      {
        name: 'Darkvision',
        description: 'You can see in dim light within 60 feet as if it were bright light',
        isPassive: true,
        active: true
      }
    ]
  };

  // Mock data for Summary tab
  adventureSummary = {
    story: 'The party has been hired by the merchant guild of Waterdeep to investigate a series of mysterious disappearances in the city\'s harbor district. Following a trail of clues, they discovered an ancient temple hidden beneath the docks, dedicated to a forgotten serpent deity. After solving a series of puzzles involving sacred animal symbols, they awakened the temple\'s guardian - a massive jade serpent. The battle has just begun.',
    characters: 'Met Captain Thorne, a gruff harbormaster who lost his nephew to the disappearances. Encountered the merchant Lyra Silvermoon, who provided information about ancient texts mentioning the temple. Briefly glimpsed a shadowy figure watching from the rooftops - possibly connected to the cult.',
    playerNotes: 'Need to remember: Captain Thorne mentioned seeing strange lights near Pier 7 three nights ago. Lyra seemed nervous when asked about her sources - investigate later? The jade mask is still floating above the dais - might be important.'
  };

  ngOnInit() {
    document.body.style.backgroundColor = '#15191B';
    document.body.style.margin = '0';
    document.body.style.padding = '0';
  }

  ngAfterViewInit() {
    // Scroll to bottom on load to show newest messages
    this.scrollToBottom();
  }

  ngOnDestroy() {
    document.body.style.backgroundColor = '';
    document.body.style.margin = '';
    document.body.style.padding = '';
  }

  setActiveTab(tab: 'skills' | 'actions' | 'backpack' | 'spells' | 'summary') {
    this.activeTab = tab;
  }

  // Utility methods
  objectKeys(obj: any): string[] {
    return Object.keys(obj || {});
  }

  setActiveSpellCategory(category: 'all' | 'cantrips' | 'class-features' | 'racial-features') {
    this.activeSpellCategory = category;
  }

  getFilteredSpells() {
    if (this.activeSpellCategory === 'all') {
      return this.spellsAndAbilities;
    }

    const categoryMap: { [key: string]: string } = {
      'cantrips': 'Cantrips',
      'class-features': 'Class Features',
      'racial-features': 'Racial Features'
    };

    const categoryName = categoryMap[this.activeSpellCategory];
    if (categoryName && this.spellsAndAbilities[categoryName]) {
      return { [categoryName]: this.spellsAndAbilities[categoryName] };
    }

    return {};
  }

  setActiveInventoryCategory(category: 'all' | 'weapons' | 'armor' | 'consumables' | 'tools' | 'miscellaneous') {
    this.activeInventoryCategory = category;
  }

  getFilteredInventory() {
    if (this.activeInventoryCategory === 'all') {
      return this.inventoryItems;
    }

    const categoryMap: { [key: string]: string } = {
      'weapons': 'Weapons',
      'armor': 'Armor',
      'consumables': 'Consumables',
      'tools': 'Tools',
      'miscellaneous': 'Miscellaneous'
    };

    const categoryName = categoryMap[this.activeInventoryCategory];
    if (categoryName && this.inventoryItems[categoryName]) {
      return { [categoryName]: this.inventoryItems[categoryName] };
    }

    return {};
  }

  private scrollToBottom(): void {
    if (this.chatColumn) {
      const element = this.chatColumn.nativeElement;
      element.scrollTop = element.scrollHeight;
    }
  }
}